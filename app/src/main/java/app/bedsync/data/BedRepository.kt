package app.bedsync.data

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import app.bedsync.ble.BedLink
import app.bedsync.ble.BedScanner
import app.bedsync.ble.BleLog
import app.bedsync.control.BedController
import app.bedsync.control.LinkStatus
import app.bedsync.control.Side
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The app's single source of truth: the two bed slots, their Bluetooth links, the scanner and
 * the controller. It lives as long as the app process.
 */
class BedRepository(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = BedStore(context)

    val log = BleLog()

    private val _slots = MutableStateFlow(Side.entries.associateWith { store.slot(it) })
    val slots: StateFlow<Map<Side, BedSlot>> = _slots.asStateFlow()

    private val _features = MutableStateFlow(store.features)
    val features: StateFlow<Features> = _features.asStateFlow()

    private val _bluetoothOn = MutableStateFlow(isBluetoothOn())
    val bluetoothOn: StateFlow<Boolean> = _bluetoothOn.asStateFlow()

    val links: Map<Side, BedLink> = Side.entries.associateWith { BedLink(context, it, scope, log) }

    val controller = BedController(
        ports = links,
        scope = scope,
        nameOf = { _slots.value.getValue(it).name },
        isSetUp = { _slots.value.getValue(it).isSetUp },
        synced = store.synced,
        selection = store.selection,
    )

    val scanner = BedScanner(context, scope)

    private var active = false
    private var choosingBed = false
    private var pauseJob: Job? = null

    init {
        links.forEach { (side, link) ->
            val slot = _slots.value.getValue(side)
            link.setDevice(slot.address, slot.deviceName)
        }
        scope.launch { controller.synced.drop(1).collect { store.synced = it } }
        scope.launch { controller.selection.drop(1).collect { store.selection = it } }
    }

    /** The app is on screen: connect to both beds. */
    fun activate() {
        active = true
        pauseJob?.cancel()
        _bluetoothOn.value = isBluetoothOn()
        if (!choosingBed) links.values.forEach { it.start() }
    }

    /**
     * The app left the screen: stop the beds now, and let go of them after a while so the
     * vendor app or another phone can connect.
     */
    fun deactivate() {
        active = false
        controller.stopAll()
        scanner.stop()
        pauseJob?.cancel()
        pauseJob = scope.launch {
            delay(DISCONNECT_AFTER_MS)
            links.filterKeys { it !in kept }.values.forEach { it.stop() }
        }
    }

    /** Beds that stay connected with the app off screen, such as the one the snore response moves. */
    private val kept = mutableSetOf<Side>()

    fun keepConnected(side: Side) {
        kept += side
        if (!choosingBed) links.getValue(side).start()
    }

    fun stopKeepingConnected(side: Side) {
        kept -= side
        if (!active && !choosingBed) links.getValue(side).stop()
    }

    /** Connects [side] if need be and waits until it is ready, or gives up after [timeoutMs]. */
    suspend fun awaitConnected(side: Side, timeoutMs: Long): Boolean {
        val link = links.getValue(side)
        if (!choosingBed) link.start()
        return withTimeoutOrNull(timeoutMs) { link.state.first { it.status == LinkStatus.CONNECTED } } != null
    }

    /**
     * Beds usually stop advertising while a phone is connected, so drop both connections while
     * the user picks a bed. STOP goes out first.
     */
    fun beginChoosingBed() {
        choosingBed = true
        controller.stopAll()
        scope.launch {
            delay(300)
            if (!choosingBed) return@launch
            links.values.forEach { it.stop() }
            scanner.start()
        }
    }

    fun endChoosingBed() {
        choosingBed = false
        scanner.stop()
        links.forEach { (side, link) -> if (active || side in kept) link.start() }
    }

    fun assign(side: Side, address: String, deviceName: String?) {
        if (_slots.value.getValue(side.other).address == address) return
        update(_slots.value.getValue(side).copy(address = address, deviceName = deviceName))
    }

    fun rename(side: Side, name: String) {
        update(_slots.value.getValue(side).copy(name = name.trim().ifEmpty { side.defaultName }))
    }

    fun forget(side: Side) {
        update(BedSlot(side, side.defaultName, null, null))
    }

    /** Swaps which bed is left and which is right, names included. */
    fun swap() {
        val left = _slots.value.getValue(Side.LEFT)
        val right = _slots.value.getValue(Side.RIGHT)
        update(right.copy(side = Side.LEFT, name = rename(right.name, Side.RIGHT, Side.LEFT)))
        update(left.copy(side = Side.RIGHT, name = rename(left.name, Side.LEFT, Side.RIGHT)))
    }

    fun reconnect(side: Side) {
        links.getValue(side).retryNow()
    }

    fun setFeatures(features: Features) {
        store.features = features
        _features.value = features
    }

    /** A default name follows the position; a name the user chose follows the bed. */
    private fun rename(name: String, from: Side, to: Side) = if (name == from.defaultName) to.defaultName else name

    private fun update(slot: BedSlot) {
        store.save(slot)
        _slots.value = _slots.value + (slot.side to slot)
        links.getValue(slot.side).setDevice(slot.address, slot.deviceName)
    }

    private fun isBluetoothOn(): Boolean =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    _bluetoothOn.value = true
                    // Only links that are wanted reconnect; the others ignore it.
                    if ((active || kept.isNotEmpty()) && !choosingBed) links.values.forEach { it.retryNow() }
                }
                BluetoothAdapter.STATE_OFF -> {
                    _bluetoothOn.value = false
                    controller.stopAll()
                    links.values.forEach { it.retryNow() }
                }
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            context,
            bluetoothReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private companion object {
        const val DISCONNECT_AFTER_MS = 30_000L
    }
}
