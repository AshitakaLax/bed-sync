package app.bedsync.quick

import app.bedsync.control.BedController
import app.bedsync.control.Side
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/**
 * Sends a tile's or the widget's action once its beds are connected. Most actions wait for all of
 * them, so synced beds stay level. STOP never waits: every bed already connected stops at once, and
 * each other bed the moment it connects.
 *
 * [connect] connects a bed if need be and says whether it is connected now.
 */
class QuickActionRunner(
    private val controller: BedController,
    private val connect: suspend (Side) -> Boolean,
    private val name: (Side) -> String,
    private val sendTimeMs: Long = 1_000,
) {
    /** Returns null when the action was sent, or why it wasn't. */
    suspend fun run(action: QuickAction, targets: Set<Side>): String? = coroutineScope {
        if (action == QuickAction.STOP) {
            controller.stopAll()
            val unreachable = targets.map { side ->
                async {
                    if (!connect(side)) return@async side
                    controller.stopAll()
                    null
                }
            }.awaitAll().filterNotNull()
            // Let the STOPs go out before anyone lets go of the connection.
            delay(sendTimeMs)
            return@coroutineScope unreachable.firstOrNull()?.let { "${name(it)} isn't reachable, so it may still be moving." }
        }
        val unreachable = targets.map { side -> async { side.takeUnless { connect(side) } } }.awaitAll().filterNotNull()
        unreachable.firstOrNull()?.let { return@coroutineScope "${name(it)} isn't reachable." }
        if (!action.perform(controller)) return@coroutineScope "The beds are busy. Try again in a moment."
        delay(sendTimeMs)
        null
    }
}
