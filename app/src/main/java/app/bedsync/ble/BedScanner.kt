package app.bedsync.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import app.bedsync.protocol.BedNames
import app.bedsync.protocol.Transports
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Looks for nearby Bluetooth devices so the user can pick their beds. */
@SuppressLint("MissingPermission")
class BedScanner(private val context: Context, private val scope: CoroutineScope) {
    data class Found(
        val address: String,
        val name: String?,
        val rssi: Int,
        val likelyBed: Boolean,
        val firstSeen: Long,
    )

    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private var stopJob: Job? = null

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            scope.launch { add(result) }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            scope.launch { results.forEach(::add) }
        }

        override fun onScanFailed(errorCode: Int) {
            scope.launch {
                _scanning.value = false
                _problem.value = "Couldn't scan (error $errorCode). Turn Bluetooth off and on, then try again."
            }
        }
    }

    fun start() {
        stop()
        _found.value = emptyList()
        _problem.value = null
        if (!Permissions.granted(context)) {
            _problem.value = "Allow Bluetooth access to look for beds."
            return
        }
        val adapter = adapter
        if (adapter == null || !adapter.isEnabled) {
            _problem.value = "Turn on Bluetooth to look for beds."
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: run {
            _problem.value = "Turn on Bluetooth to look for beds."
            return
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(null, settings, callback)
        } catch (e: SecurityException) {
            _problem.value = "Allow Bluetooth access to look for beds."
            return
        }
        _scanning.value = true
        stopJob = scope.launch {
            delay(SCAN_MS)
            stop()
        }
    }

    fun stop() {
        stopJob?.cancel()
        stopJob = null
        if (_scanning.value) {
            try {
                adapter?.bluetoothLeScanner?.stopScan(callback)
            } catch (_: Exception) {
            }
        }
        _scanning.value = false
    }

    private fun add(result: ScanResult) {
        val name = result.scanRecord?.deviceName ?: try {
            result.device.name
        } catch (e: SecurityException) {
            null
        }
        val services = result.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
        val likely = BedNames.looksLikeBed(name) || services.any { it in Transports.bedServices }
        val address = result.device.address
        _found.update { list ->
            val old = list.firstOrNull { it.address == address }
            val entry = Found(address, name ?: old?.name, result.rssi, likely || old?.likelyBed == true, old?.firstSeen ?: System.nanoTime())
            // Beds first, then in the order they were found, so rows don't jump around.
            (list.filterNot { it.address == address } + entry)
                .sortedWith(compareByDescending<Found> { it.likelyBed }.thenBy { it.firstSeen })
        }
    }

    private companion object {
        const val SCAN_MS = 20_000L
    }
}
