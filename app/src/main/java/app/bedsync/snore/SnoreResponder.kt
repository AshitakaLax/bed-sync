package app.bedsync.snore

import app.bedsync.control.Side
import app.bedsync.protocol.Motor
import app.bedsync.protocol.Position
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Decides when to move the bed about snoring, for one night.
 *
 * It responds while snoring is going on, but not in the first [SnoreSettings.startDelayMin]
 * minutes, not more often than every [SnoreSettings.cooldownMin] minutes, and not more than
 * [SnoreSettings.maxResponses] times. A response that fails is tried again two minutes later. With
 * [SnoreResponse.RAISE_HEAD] it can lower the head again by as much as it raised it, once it has
 * been quiet for [SnoreSettings.lowerAfterQuietMin] minutes.
 */
class SnoreResponder(
    private val scope: CoroutineScope,
    private val settings: SnoreSettings,
    private val clock: () -> Long,
    private val beds: Beds,
    private val onAction: (SnoreAction) -> Unit,
) {
    /** The beds, as the responder sees them. Each move returns null when done, or why it wasn't. */
    interface Beds {
        fun name(side: Side): String

        suspend fun press(side: Side, code: Int): String?

        suspend fun move(side: Side, code: Int, label: String, durationMs: Long): String?
    }

    private val _responses = MutableStateFlow(0)
    val responses: StateFlow<Int> = _responses.asStateFlow()

    /** When the next response could happen, if snoring went on; null when no more will. */
    private val _nextPossible = MutableStateFlow<Long?>(null)
    val nextPossible: StateFlow<Long?> = _nextPossible.asStateFlow()

    private var startedAt = 0L
    private var snoring = false
    private var busy = false
    private var lowering = false
    private var lastResponse: Long? = null
    private var lastFailure: Long? = null
    private var raisedMs = 0L
    private var lowerJob: Job? = null
    private var actionJob: Job? = null

    fun start() {
        startedAt = clock()
        updateNextPossible()
    }

    fun onEvent(event: SnoreDetector.Event) {
        when (event) {
            is SnoreDetector.SnoringStarted -> {
                snoring = true
                // Snoring again calls off a lowering still waiting for quiet, not one already moving.
                if (!lowering) lowerJob?.cancel()
                maybeRespond()
            }
            is SnoreDetector.Sound -> if (snoring) maybeRespond()
            is SnoreDetector.SnoringEnded -> {
                snoring = false
                scheduleLower()
            }
        }
    }

    /** Listening stopped: any move in progress is stopped and nothing more is scheduled. */
    fun stop() {
        lowerJob?.cancel()
        actionJob?.cancel()
    }

    private fun maybeRespond() {
        val now = clock()
        if (busy || now < earliest()) return
        busy = true
        actionJob = scope.launch {
            val side = settings.side
            val name = beds.name(side)
            val (problem, text) = try {
                when (settings.response) {
                    SnoreResponse.ANTI_SNORE ->
                        beds.press(side, Position.ANTI_SNORE.recall) to "$name to the Anti-snore position"
                    SnoreResponse.RAISE_HEAD -> {
                        val ms = settings.raiseSeconds * 1000L
                        beds.move(side, Motor.HEAD.up, "Snore response", ms).also { if (it == null) raisedMs += ms } to
                            "Raised the head of $name (${settings.raiseSeconds} s)"
                    }
                }
            } finally {
                busy = false
            }
            if (problem == null) {
                lastResponse = now
                lastFailure = null
                _responses.value++
                onAction(SnoreAction(now, side, SnoreAction.Kind.RESPONSE, ok = true, text))
            } else {
                lastFailure = now
                onAction(SnoreAction(now, side, SnoreAction.Kind.RESPONSE, ok = false, problem))
            }
            updateNextPossible()
        }
    }

    /** The first moment a response is allowed, or [Long.MAX_VALUE] once the night's are used up. */
    private fun earliest(): Long {
        if (_responses.value >= settings.maxResponses) return Long.MAX_VALUE
        return maxOf(
            startedAt + settings.startDelayMin * MINUTE,
            lastResponse?.let { it + settings.cooldownMin * MINUTE } ?: 0L,
            lastFailure?.let { it + RETRY_AFTER_FAILURE_MS } ?: 0L,
        )
    }

    private fun updateNextPossible() {
        _nextPossible.value = earliest().takeIf { it != Long.MAX_VALUE }
    }

    private fun scheduleLower() {
        if (settings.response != SnoreResponse.RAISE_HEAD || settings.lowerAfterQuietMin <= 0 || raisedMs <= 0) return
        lowerJob?.cancel()
        lowerJob = scope.launch {
            delay(settings.lowerAfterQuietMin * MINUTE)
            if (snoring || busy) return@launch
            busy = true
            lowering = true
            val side = settings.side
            var lowered = 0L
            var problem: String? = null
            try {
                // One move is capped below the controller's limit, so a long raise comes down in parts.
                while (raisedMs > 0 && problem == null) {
                    if (lowered > 0) delay(PAUSE_BETWEEN_PARTS_MS)
                    val ms = minOf(raisedMs, MAX_LOWER_MS)
                    problem = beds.move(side, Motor.HEAD.down, "Snore response", ms)
                    if (problem == null) {
                        raisedMs -= ms
                        lowered += ms
                    }
                }
            } finally {
                busy = false
                lowering = false
            }
            if (lowered > 0) {
                onAction(SnoreAction(clock(), side, SnoreAction.Kind.LOWER, ok = true, "Lowered the head of ${beds.name(side)} (${lowered / 1000} s)"))
            }
            problem?.let { onAction(SnoreAction(clock(), side, SnoreAction.Kind.LOWER, ok = false, it)) }
        }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val RETRY_AFTER_FAILURE_MS = 2 * MINUTE

        /** Below the controller's 30 s limit for one move. */
        const val MAX_LOWER_MS = 25_000L

        /** Lets one part's STOP reach the bed before the next part starts. */
        const val PAUSE_BETWEEN_PARTS_MS = 500L
    }
}
