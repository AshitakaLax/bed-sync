package app.bedsync.protocol

import java.util.Locale
import java.util.UUID

/*
 * The Richmat WiLinke protocol as the SVEN & SON app (com.richmat.svenson 2.0.1) speaks it for
 * the GGRM / HJH89 handset. The codes come from that app's GGRM layout; the timing from its
 * send loop. A command is `6E 01 00 code sum`, where sum is the low byte of the first four.
 */

/** Codes for the buttons that are not motors or positions. */
object Codes {
    const val STOP = 0x6E
    const val LIGHT = 0x3C
    const val MASSAGE_HEAD = 0x4C
    const val MASSAGE_FOOT = 0x4E
    const val MASSAGE_MODE = 0x48

    /** The app labels this "TIMER / ALL OFF"; its "10MIN" button sends the same code. */
    const val MASSAGE_TIMER_ALL_OFF = 0x5F
    const val MASSAGE_10_MIN = 0x5F
    const val MASSAGE_20_MIN = 0x63
    const val MASSAGE_30_MIN = 0x61
}

/** A motor moves while its code keeps arriving and stops on [Codes.STOP]. */
enum class Motor(val label: String, val up: Int, val down: Int) {
    HEAD("Head", 0x24, 0x25),
    FEET("Feet", 0x26, 0x27),
    PILLOW("Pillow tilt", 0x3F, 0x40),
    LUMBAR("Lumbar", 0x41, 0x42),
}

/** A preset: a tap recalls it, and holding for three seconds saves it when [save] is set. */
enum class Position(val label: String, val recall: Int, val save: Int?) {
    FLAT("Flat", 0x31, null),
    ZERO_G("Zero G", 0x45, 0x66),
    ANTI_SNORE("Anti-snore", 0x46, 0x69),
    MEMORY("Memory", 0x2E, 0x2B),
}

/** WiLinke services take full frames; the Nordic UART service takes the bare code. */
enum class Framing { WILINKE, BARE }

data class Transport(
    val key: String,
    val service: UUID,
    val write: UUID,
    val notify: UUID,
    val framing: Framing,
)

object Transports {
    private fun uuid(value: String): UUID = UUID.fromString(value)

    /**
     * Tried in order. The first four are the SVEN & SON app's, in its order; the last three are
     * the other services Richmat receivers use, which the Home Assistant integration also tries.
     */
    val ALL: List<Transport> = listOf(
        Transport(
            "W1",
            uuid("0000fee9-0000-1000-8000-00805f9b34fb"),
            uuid("d44bc439-abfd-45a2-b575-925416129600"),
            uuid("d44bc439-abfd-45a2-b575-925416129601"),
            Framing.WILINKE,
        ),
        Transport(
            "W2",
            uuid("0000fee9-0000-1000-8000-00805f9b34bb"),
            uuid("d44bc439-abfd-45a2-b575-925416129622"),
            uuid("d44bc439-abfd-45a2-b575-925416129611"),
            Framing.WILINKE,
        ),
        Transport(
            "N1",
            uuid("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
            uuid("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
            uuid("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
            Framing.BARE,
        ),
        Transport(
            "W4",
            uuid("0000fff0-0000-1000-8000-00805f9b34fb"),
            uuid("0000fff2-0000-1000-8000-00805f9b34fb"),
            uuid("0000fff1-0000-1000-8000-00805f9b34fb"),
            Framing.WILINKE,
        ),
        Transport(
            "W3",
            uuid("0000ffe0-0000-1000-8000-00805f9b34fb"),
            uuid("0000ffe2-0000-1000-8000-00805f9b34fb"),
            uuid("0000ffe1-0000-1000-8000-00805f9b34fb"),
            Framing.WILINKE,
        ),
        Transport(
            "W5",
            uuid("0000e0ff-3c17-d293-8e48-14fe2e4da212"),
            uuid("00000002-3c17-d293-8e48-14fe2e4da212"),
            uuid("00000003-3c17-d293-8e48-14fe2e4da212"),
            Framing.WILINKE,
        ),
        Transport(
            "W0",
            uuid("8ebd4f76-da9d-4b5a-a96e-8ebfbeb622e7"),
            uuid("d44bc439-abfd-45a2-b575-925416129600"),
            uuid("d44bc439-abfd-45a2-b575-925416129601"),
            Framing.WILINKE,
        ),
    )

    /** Only the FEE9 services are specific enough to mark a scanned device as a bed. */
    val bedServices: Set<UUID> = setOf(ALL[0].service, ALL[1].service)
}

object Frames {
    fun command(code: Int, framing: Framing): ByteArray = when (framing) {
        Framing.BARE -> byteArrayOf(code.toByte())
        Framing.WILINKE -> withSum(0x6E, 0x01, 0x00, code)
    }

    /** The app sends this once on WiLinke services, 300 ms after turning on notifications. */
    val EXIT_LIMIT: ByteArray = withSum(0x6E, 0x02, 0x01, 0x00)

    fun withSum(vararg bytes: Int): ByteArray {
        val frame = ByteArray(bytes.size + 1)
        var sum = 0
        bytes.forEachIndexed { index, value ->
            frame[index] = value.toByte()
            sum += value
        }
        frame[bytes.size] = sum.toByte()
        return frame
    }

    fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { String.format(Locale.US, "%02X", it.toInt() and 0xFF) }
}

object Timing {
    /** The app repeats a held code every 150 ms; 110 ms for TWRM and MLRM, 170 ms for Nordic 6BRM. */
    fun repeatIntervalMs(deviceName: String?, framing: Framing): Long {
        val prefix = deviceName?.trim()?.take(4)?.uppercase(Locale.US)
        return when {
            framing == Framing.BARE && prefix == "6BRM" -> 170L
            prefix == "TWRM" || prefix == "MLRM" -> 110L
            else -> 150L
        }
    }

    /** After letting go of a motor button the app waits this long, then sends STOP. */
    const val RELEASE_DELAY_MS = 50L

    /** A one-press button is followed by STOP after this long. */
    const val TAP_RELEASE_MS = 150L

    /** How long a position button is held to save it. */
    const val SAVE_HOLD_MS = 3_000L

    /** A held motor stops by itself after this long, in case a release is ever missed. */
    const val MAX_HOLD_MS = 30_000L

    const val EXIT_LIMIT_DELAY_MS = 300L
}

object BedNames {
    private val REMOTE_CODE = Regex("^[0-9A-Z]{2}R[MNU]")

    /** Richmat receivers advertise a name that starts with a remote code such as QRRM or GGRM. */
    fun looksLikeBed(name: String?): Boolean =
        name != null && REMOTE_CODE.containsMatchIn(name.trim().uppercase(Locale.US))
}
