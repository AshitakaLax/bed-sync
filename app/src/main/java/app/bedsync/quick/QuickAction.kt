package app.bedsync.quick

import app.bedsync.control.BedController
import app.bedsync.protocol.Codes
import app.bedsync.protocol.Position

/**
 * The one-press actions on the Quick Settings tiles and the home-screen widget. Each goes to the
 * beds the remote controls, with Sync as it is set, except STOP, which stops every bed.
 */
enum class QuickAction(val label: String, private val position: Position?) {
    FLAT("Flat", Position.FLAT),
    ZERO_G("Zero G", Position.ZERO_G),
    ANTI_SNORE("Anti-snore", Position.ANTI_SNORE),
    MEMORY("Memory", Position.MEMORY),
    LIGHT("Light", null),
    STOP("Stop", null),
    ;

    /** Sends the action through the remote's controller. Returns false if it was refused. */
    fun perform(controller: BedController): Boolean = when (this) {
        STOP -> {
            controller.stopAll()
            true
        }
        LIGHT -> controller.tap(Codes.LIGHT, "Light")
        else -> controller.tap(position!!.recall, position.label)
    }

    /** What the widget says once it was sent, for example "Flat: both beds". */
    fun done(targets: String): String = if (this == STOP) "Stopped $targets" else "$label: $targets"
}
