package app.bedsync.control

import app.bedsync.protocol.Codes
import app.bedsync.protocol.Position
import app.bedsync.protocol.Timing
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turns button presses into commands for one or both beds.
 *
 * The selection picks the bed the buttons control. Sync mirrors every command to the other bed,
 * in the same tick, so both move together. A command whose beds are not all connected is refused
 * rather than sent to only one of them, so synced beds never drift apart. All calls are expected
 * on one thread (the main thread in the app).
 */
class BedController(
    private val ports: Map<Side, BedPort>,
    private val scope: CoroutineScope,
    private val nameOf: (Side) -> String = { it.defaultName },
    private val isSetUp: (Side) -> Boolean = { true },
    synced: Boolean = false,
    selection: Selection = Selection.LEFT,
) {
    data class Moving(val label: String, val targets: Set<Side>)

    data class SaveProgress(val position: Position, val fraction: Float, val saved: Boolean = false)

    private val _synced = MutableStateFlow(synced)
    val synced: StateFlow<Boolean> = _synced.asStateFlow()

    private val _selection = MutableStateFlow(selection)
    val selection: StateFlow<Selection> = _selection.asStateFlow()

    private val _moving = MutableStateFlow<Moving?>(null)
    val moving: StateFlow<Moving?> = _moving.asStateFlow()

    private val _saveProgress = MutableStateFlow<SaveProgress?>(null)
    val saveProgress: StateFlow<SaveProgress?> = _saveProgress.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Short notices for the user: why a press was refused, what was saved, why motion stopped. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private sealed interface Gesture {
        val targets: Set<Side>
        val job: Job
    }

    private class Hold(override val targets: Set<Side>, override val job: Job) : Gesture

    private class Press(val position: Position, override val targets: Set<Side>, override val job: Job) : Gesture

    /** An automatic one-press command, until its STOP is sent. */
    private class Tap(override val targets: Set<Side>, override val job: Job) : Gesture

    /** The press in progress. Like the vendor app, a second press is ignored until it ends. */
    private var gesture: Gesture? = null

    fun select(selection: Selection) {
        _selection.value = selection
    }

    fun setSynced(on: Boolean) {
        if (on == _synced.value) return
        when (val current = gesture) {
            is Hold -> endHold()
            is Press -> cancelPosition(current.position)
            is Tap, null -> Unit
        }
        _synced.value = on
    }

    /** The beds a command goes to now: the selected one, plus its partner when synced. */
    fun targets(): Set<Side> {
        val side = _selection.value.side
        return if (_synced.value || side == null) setOf(Side.LEFT, Side.RIGHT) else setOf(side)
    }

    /** Starts moving a motor. Returns false if the press was refused. */
    fun startHold(code: Int, label: String): Boolean {
        if (gesture != null) return false
        val targets = checkTargets() ?: return false
        beginHold(code, label, targets)
        return true
    }

    private fun beginHold(code: Int, label: String, targets: Set<Side>): Hold {
        _moving.value = Moving(label, targets)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val problem = repeatUntilProblem(code, targets)
            // Only reached when the hold ended by itself: a bed dropped out or the time limit hit.
            if (gesture?.job === coroutineContext.job) {
                gesture = null
                _moving.value = null
            }
            sendStop(targets)
            _messages.tryEmit(problem)
        }
        val hold = Hold(targets, job)
        gesture = hold
        job.start()
        return hold
    }

    /** How a move made without a button press went. */
    enum class AutoResult { DONE, BUSY, NOT_CONNECTED, INTERRUPTED }

    /**
     * Sends a one-press command to [side] alone, whatever the selection and sync say: an automatic
     * response such as the snore response moves only the bed it is meant for.
     */
    fun tapOn(side: Side, code: Int): AutoResult {
        if (gesture != null) return AutoResult.BUSY
        if (ports[side]?.state?.value?.status != LinkStatus.CONNECTED) return AutoResult.NOT_CONNECTED
        val target = setOf(side)
        // Held as a gesture until its STOP is out, so that STOP can't cut short a press made meanwhile.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                send(target, code, WriteKind.NORMAL)
                delay(Timing.TAP_RELEASE_MS)
                sendStop(target)
            } finally {
                if (gesture?.job === coroutineContext.job) gesture = null
            }
        }
        gesture = Tap(target, job)
        job.start()
        return AutoResult.DONE
    }

    /** Runs a motor on [side] alone for [durationMs], then stops it, like holding its button that long. */
    suspend fun moveOn(side: Side, code: Int, label: String, durationMs: Long): AutoResult {
        if (gesture != null) return AutoResult.BUSY
        if (ports[side]?.state?.value?.status != LinkStatus.CONNECTED) return AutoResult.NOT_CONNECTED
        val hold = beginHold(code, label, setOf(side))
        var intact = false
        try {
            delay(durationMs)
            // STOP, a lost connection or the time limit would already have ended it.
            intact = gesture === hold
        } finally {
            if (gesture === hold) endHold()
        }
        return if (intact) AutoResult.DONE else AutoResult.INTERRUPTED
    }

    /** Ends a motor press: waits briefly, then sends STOP, as the vendor app does. */
    fun endHold() {
        val hold = gesture as? Hold ?: return
        gesture = null
        _moving.value = null
        if (!hold.job.isActive) return
        hold.job.cancel()
        scope.launch {
            delay(Timing.RELEASE_DELAY_MS)
            sendStop(hold.targets)
        }
    }

    /** Sends a one-press command, followed by STOP. */
    fun tap(code: Int, label: String): Boolean {
        if (gesture != null) return false
        val targets = checkTargets() ?: return false
        scope.launch {
            send(targets, code, WriteKind.NORMAL)
            delay(Timing.TAP_RELEASE_MS)
            sendStop(targets)
        }
        return true
    }

    /**
     * Starts a press on a position button. Letting go within three seconds recalls the position;
     * holding longer saves the beds' current position into it.
     */
    fun pressPosition(position: Position): Boolean {
        val saveCode = position.save ?: return tap(position.recall, position.label)
        if (gesture != null) return false
        val targets = checkTargets() ?: return false
        _saveProgress.value = SaveProgress(position, 0f)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val steps = 30
            for (step in 1..steps) {
                delay(Timing.SAVE_HOLD_MS / steps)
                _saveProgress.value = SaveProgress(position, step / steps.toFloat())
            }
            send(targets, saveCode, WriteKind.NORMAL)
            _saveProgress.value = SaveProgress(position, 1f, saved = true)
            _messages.tryEmit("${position.label} saved on ${describe(targets)}.")
        }
        gesture = Press(position, targets, job)
        job.start()
        return true
    }

    /** The finger lifted from a position button. */
    fun releasePosition(position: Position) = finishPress(position, recall = true)

    /** The finger slid off a position button: nothing is recalled. */
    fun cancelPosition(position: Position) = finishPress(position, recall = false)

    private fun finishPress(position: Position, recall: Boolean) {
        val press = gesture as? Press ?: return
        if (press.position != position) return
        gesture = null
        _saveProgress.value = null
        val saved = !press.job.isActive
        press.job.cancel()
        if (!saved && !recall) return
        scope.launch {
            if (!saved) send(press.targets, position.recall, WriteKind.NORMAL)
            delay(Timing.TAP_RELEASE_MS)
            sendStop(press.targets)
        }
    }

    /** Stops everything on both beds, whatever is selected. */
    fun stopAll() {
        gesture?.job?.cancel()
        gesture = null
        _moving.value = null
        _saveProgress.value = null
        val all = Side.entries.toSet()
        scope.launch {
            sendStop(all)
            delay(100)
            sendStop(all)
        }
    }

    private suspend fun repeatUntilProblem(code: Int, targets: Set<Side>): String = coroutineScope {
        val lost = CompletableDeferred<Side>()
        val loops = targets.map { side ->
            val port = ports.getValue(side)
            launch {
                while (true) {
                    if (!port.sendCode(code, WriteKind.REPEAT)) {
                        lost.complete(side)
                        return@launch
                    }
                    delay(port.repeatIntervalMs)
                }
            }
        }
        val side = withTimeoutOrNull(Timing.MAX_HOLD_MS) { lost.await() }
        loops.forEach { it.cancel() }
        when {
            side == null -> "Stopped after ${Timing.MAX_HOLD_MS / 1000} seconds. Press again to keep going."
            targets.size > 1 -> "${nameOf(side)} lost its connection, so both beds stopped."
            else -> "${nameOf(side)} lost its connection and stopped."
        }
    }

    /** The current targets, or null after telling the user why one of them can't be used. */
    private fun checkTargets(): Set<Side>? {
        val targets = targets()
        val missing = targets.firstOrNull { ports[it]?.state?.value?.status != LinkStatus.CONNECTED }
            ?: return targets
        val problem = if (!isSetUp(missing)) {
            "Choose your ${missing.defaultName.lowercase(Locale.ROOT)} first. Tap Beds at the top."
        } else {
            "${nameOf(missing)} isn't connected yet."
        }
        val prefix = when {
            targets.size == 1 -> ""
            _synced.value -> "Sync is on, so both beds need to be connected. "
            else -> "Both beds are selected. "
        }
        _messages.tryEmit(prefix + problem)
        return null
    }

    private fun describe(targets: Set<Side>): String =
        if (targets.size > 1) "both beds" else nameOf(targets.first())

    private fun send(targets: Set<Side>, code: Int, kind: WriteKind) {
        targets.forEach { ports[it]?.sendCode(code, kind) }
    }

    private fun sendStop(targets: Set<Side>) = send(targets, Codes.STOP, WriteKind.STOP)
}
