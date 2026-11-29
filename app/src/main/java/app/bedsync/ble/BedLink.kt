package app.bedsync.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import app.bedsync.control.BedPort
import app.bedsync.control.LinkState
import app.bedsync.control.LinkStatus
import app.bedsync.control.Side
import app.bedsync.control.WriteKind
import app.bedsync.protocol.Framing
import app.bedsync.protocol.Frames
import app.bedsync.protocol.Timing
import app.bedsync.protocol.Transport
import app.bedsync.protocol.Transports
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Bluetooth connection to one bed. It connects, finds the bed's Richmat service, and writes
 * commands one at a time, as Android requires. It reconnects by itself while it is wanted.
 *
 * Everything runs on [scope]'s thread (the main thread); GATT callbacks hop onto it.
 */
@SuppressLint("MissingPermission")
class BedLink(
    private val context: Context,
    override val side: Side,
    private val scope: CoroutineScope,
    private val log: BleLog,
) : BedPort {
    private class Pending(val frame: ByteArray, val kind: WriteKind)

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val _state = MutableStateFlow(LinkState(LinkStatus.NOT_SET))
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private var address: String? = null
    private var deviceName: String? = null
    private var wanted = false
    private var attempt = 0
    private var gatt: BluetoothGatt? = null
    private var transport: Transport? = null
    private var retryJob: Job? = null
    private var timeoutJob: Job? = null
    private var pumpJob: Job? = null
    private val pending = ArrayDeque<Pending>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastLoggedRepeat: ByteArray? = null

    @Volatile private var writeDone: CompletableDeferred<Int>? = null

    @Volatile private var descriptorDone: CompletableDeferred<Int>? = null

    override val repeatIntervalMs: Long
        get() = Timing.repeatIntervalMs(deviceName, transport?.framing ?: Framing.WILINKE)

    /** Points this link at a bed (or at nothing), reconnecting if needed. */
    fun setDevice(address: String?, name: String?) {
        deviceName = name
        if (address == this.address) return
        teardown()
        this.address = address
        attempt = 0
        _state.value = if (address == null) LinkState(LinkStatus.NOT_SET) else LinkState(LinkStatus.OFF)
        if (wanted) connect()
    }

    /** Keep this bed connected until [stop]. */
    fun start() {
        wanted = true
        if (gatt == null && retryJob?.isActive != true) {
            attempt = 0
            connect()
        }
    }

    fun stop() {
        wanted = false
        teardown()
        _state.value = if (address == null) LinkState(LinkStatus.NOT_SET) else LinkState(LinkStatus.OFF, "Not connected")
    }

    override fun wake() {
        if (wanted && _state.value.status == LinkStatus.RETRYING) retryNow()
    }

    /** Drops any connection or pending retry and tries again now. */
    fun retryNow() {
        if (!wanted) return
        teardown()
        attempt = 0
        connect()
    }

    override fun sendCode(code: Int, kind: WriteKind): Boolean {
        val current = transport ?: return false
        if (_state.value.status != LinkStatus.CONNECTED) return false
        enqueue(Frames.command(code, current.framing), kind)
        return true
    }

    private fun enqueue(frame: ByteArray, kind: WriteKind) {
        when (kind) {
            WriteKind.STOP -> pending.removeAll { it.kind == WriteKind.REPEAT }
            // The bed is still busy with the last repeat; sending another would only queue lag.
            WriteKind.REPEAT -> if (pending.any { it.kind == WriteKind.REPEAT }) return
            WriteKind.NORMAL -> Unit
        }
        pending.addLast(Pending(frame, kind))
        wake.trySend(Unit)
    }

    private fun connect() {
        retryJob?.cancel()
        val target = address ?: run {
            _state.value = LinkState(LinkStatus.NOT_SET)
            return
        }
        if (!Permissions.canConnect(context)) {
            _state.value = LinkState(LinkStatus.OFF, "Needs Bluetooth permission")
            return
        }
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = LinkState(LinkStatus.OFF, "Bluetooth is off")
            return
        }
        val device = try {
            adapter.getRemoteDevice(target)
        } catch (e: IllegalArgumentException) {
            _state.value = LinkState(LinkStatus.OFF, "Invalid address")
            return
        }
        _state.value = LinkState(LinkStatus.CONNECTING)
        log.add(side, "Connecting to $target")
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        timeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            log.add(side, "Gave up after ${CONNECT_TIMEOUT_MS / 1000} s")
            failAndRetry("Not found")
        }
    }

    private fun failAndRetry(detail: String) {
        teardown()
        if (!wanted) {
            _state.value = LinkState(LinkStatus.OFF, detail)
            return
        }
        attempt++
        val wait = min(MAX_RETRY_MS, 2_000L shl min(attempt - 1, 3))
        _state.value = LinkState(LinkStatus.RETRYING, "$detail. Trying again in ${wait / 1000} s")
        retryJob = scope.launch {
            delay(wait)
            if (wanted) connect()
        }
    }

    private fun teardown() {
        retryJob?.cancel()
        retryJob = null
        timeoutJob?.cancel()
        timeoutJob = null
        pumpJob?.cancel()
        pumpJob = null
        pending.clear()
        lastLoggedRepeat = null
        writeDone?.cancel()
        writeDone = null
        descriptorDone?.cancel()
        descriptorDone = null
        transport = null
        gatt?.let { old ->
            try {
                old.disconnect()
            } catch (_: SecurityException) {
            }
            old.close()
        }
        gatt = null
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            scope.launch { onConnectionChange(g, status, newState) }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            scope.launch { onServices(g, status) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeDone?.complete(status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            descriptorDone?.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            log.add(side, "RX ${Frames.hex(value)}")
        }

        @Deprecated("Called instead of the three-argument form before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                c.value?.let { log.add(side, "RX ${Frames.hex(it)}") }
            }
        }
    }

    private suspend fun onConnectionChange(g: BluetoothGatt, status: Int, newState: Int) {
        if (g !== gatt) {
            g.close()
            return
        }
        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
            log.add(side, "Connected; reading services")
            delay(250)
            if (g !== gatt) return
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            if (!g.discoverServices()) failAndRetry("Couldn't read the bed's services")
        } else {
            val wasConnected = _state.value.status == LinkStatus.CONNECTED
            log.add(side, "Disconnected (status $status)")
            failAndRetry(if (wasConnected) "Connection lost" else "Couldn't connect")
        }
    }

    private suspend fun onServices(g: BluetoothGatt, status: Int) {
        if (g !== gatt) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            failAndRetry("Couldn't read the bed's services")
            return
        }
        val found = findTransport(g)
        if (found == null) {
            log.add(side, "No Richmat service. Services: ${g.services.joinToString { it.uuid.toString() }}")
            wanted = false
            teardown()
            _state.value = LinkState(LinkStatus.OFF, "This doesn't look like a Richmat bed")
            return
        }
        val (chosen, write, notify) = found
        log.add(side, "Using ${chosen.key} service ${chosen.service}")
        if (notify != null) enableNotifications(g, notify)
        if (g !== gatt) return
        transport = chosen
        pumpJob = scope.launch { pump(g, write) }
        if (chosen.framing == Framing.WILINKE) {
            delay(Timing.EXIT_LIMIT_DELAY_MS)
            if (g !== gatt) return
            enqueue(Frames.EXIT_LIMIT, WriteKind.NORMAL)
        }
        timeoutJob?.cancel()
        timeoutJob = null
        attempt = 0
        _state.value = LinkState(LinkStatus.CONNECTED, chosen.key)
    }

    private data class Found(
        val transport: Transport,
        val write: BluetoothGattCharacteristic,
        val notify: BluetoothGattCharacteristic?,
    )

    private fun findTransport(g: BluetoothGatt): Found? {
        for (candidate in Transports.ALL) {
            val service = g.getService(candidate.service) ?: continue
            val notify = service.getCharacteristic(candidate.notify)
            // Some receivers have one characteristic that both notifies and takes writes.
            val write = service.getCharacteristic(candidate.write)?.takeIf { it.isWritable() }
                ?: notify?.takeIf { it.isWritable() }
                ?: continue
            return Found(candidate, write, notify?.takeIf { it.canNotify() })
        }
        return null
    }

    private suspend fun enableNotifications(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (!g.setCharacteristicNotification(characteristic, true)) return
        val cccd = characteristic.getDescriptor(CCCD) ?: return
        val value = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        val done = CompletableDeferred<Int>()
        descriptorDone = done
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            cccd.value = value
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
        if (started) withTimeoutOrNull(2_000) { done.await() }
        descriptorDone = null
    }

    private suspend fun pump(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        var failures = 0
        while (true) {
            val next = pending.removeFirstOrNull()
            if (next == null) {
                wake.receive()
                continue
            }
            val ok = write(g, characteristic, next.frame)
            logWrite(next, ok)
            failures = if (ok) 0 else failures + 1
            // Android can take up to 20 s to notice a bed that went away. Writes failing in a row
            // mean it has, and the controller must hear now, so a synced move stops on both beds.
            if (failures >= MAX_WRITE_FAILURES) {
                log.add(side, "Writes keep failing; reconnecting")
                failAndRetry("Connection lost")
                return
            }
        }
    }

    /** Logs each frame, but a held button's repeats only once. */
    private fun logWrite(item: Pending, ok: Boolean) {
        if (ok && item.kind == WriteKind.REPEAT && lastLoggedRepeat?.contentEquals(item.frame) == true) return
        lastLoggedRepeat = if (item.kind == WriteKind.REPEAT) item.frame else null
        val suffix = if (item.kind == WriteKind.REPEAT) " (repeating)" else ""
        log.add(side, (if (ok) "TX " else "TX failed ") + Frames.hex(item.frame) + suffix)
    }

    private suspend fun write(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val noResponse = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val done = CompletableDeferred<Int>()
        writeDone = done
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(characteristic, value, type) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = type
                @Suppress("DEPRECATION")
                characteristic.value = value
                @Suppress("DEPRECATION")
                g.writeCharacteristic(characteristic)
            }
        } catch (e: SecurityException) {
            false
        }
        if (!started) {
            writeDone = null
            return false
        }
        // A write without response is confirmed when the stack has taken it; if that confirmation
        // is slow, carry on rather than hold up a moving motor.
        val status = withTimeoutOrNull(if (noResponse) NO_RESPONSE_WAIT_MS else WRITE_TIMEOUT_MS) { done.await() }
        writeDone = null
        return status == BluetoothGatt.GATT_SUCCESS || (status == null && noResponse)
    }

    private fun BluetoothGattCharacteristic.isWritable(): Boolean =
        properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0

    private fun BluetoothGattCharacteristic.canNotify(): Boolean =
        properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

    private companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val MAX_RETRY_MS = 15_000L
        const val WRITE_TIMEOUT_MS = 1_000L
        const val NO_RESPONSE_WAIT_MS = 250L
        const val MAX_WRITE_FAILURES = 3
    }
}
