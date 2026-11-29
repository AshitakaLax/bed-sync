package app.bedsync.control

import kotlinx.coroutines.flow.StateFlow

enum class Side(val defaultName: String) {
    LEFT("Left bed"),
    RIGHT("Right bed");

    val other: Side get() = if (this == LEFT) RIGHT else LEFT
}

/** Which bed the buttons control. With sync on, the other bed copies the selected one. */
enum class Selection(val side: Side?) {
    LEFT(Side.LEFT),
    BOTH(null),
    RIGHT(Side.RIGHT),
}

enum class LinkStatus { NOT_SET, OFF, CONNECTING, CONNECTED, RETRYING }

data class LinkState(val status: LinkStatus, val detail: String? = null)

/** REPEAT frames may be dropped while the bed is busy; STOP frames jump ahead of them. */
enum class WriteKind { REPEAT, NORMAL, STOP }

/** One bed as the controller sees it. The Bluetooth link implements it; tests fake it. */
interface BedPort {
    val side: Side
    val state: StateFlow<LinkState>
    val repeatIntervalMs: Long

    /** Queues a command for the bed. Returns false when the bed is not connected. */
    fun sendCode(code: Int, kind: WriteKind): Boolean

    /** Someone is waiting on this bed: if it is between connection attempts, try again now. */
    fun wake() {}
}
