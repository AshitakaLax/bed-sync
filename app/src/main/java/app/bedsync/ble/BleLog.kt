package app.bedsync.ble

import app.bedsync.control.Side
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The last few hundred Bluetooth events, for the troubleshooting screen. Safe from any thread. */
class BleLog(private val capacity: Int = 400) {
    data class Entry(val timeMs: Long, val side: Side?, val text: String)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun add(side: Side?, text: String) {
        val entry = Entry(System.currentTimeMillis(), side, text)
        _entries.update { (it + entry).takeLast(capacity) }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
