package app.bedsync.snore

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.bedsync.control.BedController.AutoResult
import app.bedsync.control.Side
import app.bedsync.data.BedRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Ties listening for snoring together: the settings, the [SnoreService] that listens, the
 * [SnoreResponder] that moves the bed, and the tracker's history. Everything here runs on the main
 * thread; the service calls in from there too.
 */
class SnoreMonitor(private val context: Context, private val beds: BedRepository) {
    /** What the Snore screen shows while listening. */
    data class Live(
        val listening: Boolean = false,
        val startingUp: Boolean = false,
        val since: Long? = null,
        val levelDb: Double = SnoreDetector.SILENCE_DB,
        val backgroundDb: Double = SnoreDetector.SILENCE_DB,
        val snoring: Boolean = false,
        val snores: Int = 0,
        val episodes: Int = 0,
        val responses: Int = 0,
        val nextResponseAt: Long? = null,
        /** False when the snore model couldn't load, so only the simpler rules are listening. */
        val modelReady: Boolean = true,
        val problem: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = context.getSharedPreferences("snore", Context.MODE_PRIVATE)
    private val log = SnoreLogStore(File(context.filesDir, "snore-log.tsv"))
    private val saving = Mutex()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<SnoreSettings> = _settings.asStateFlow()

    private val _nights = MutableStateFlow<List<SnoreNight>>(emptyList())

    /** Every night listened to, oldest first. */
    val nights: StateFlow<List<SnoreNight>> = _nights.asStateFlow()

    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live.asStateFlow()

    private var responder: SnoreResponder? = null
    private var watchers: List<Job> = emptyList()
    private var session: SnoreSettings? = null

    init {
        scope.launch {
            val stored = withContext(Dispatchers.IO) { log.load() }
            _nights.update { current -> stored + current }
        }
    }

    /** Settings can't change while listening; the night runs with what it started with. */
    fun updateSettings(settings: SnoreSettings) {
        if (session != null) return
        _settings.value = settings
        prefs.edit()
            .putString("side", settings.side.name)
            .putString("response", settings.response.name)
            .putInt("raiseSeconds", settings.raiseSeconds)
            .putInt("lowerAfterQuietMin", settings.lowerAfterQuietMin)
            .putInt("startDelayMin", settings.startDelayMin)
            .putInt("cooldownMin", settings.cooldownMin)
            .putInt("maxResponses", settings.maxResponses)
            .putString("sensitivity", settings.sensitivity.name)
            .apply()
    }

    /** Starts listening. The microphone permission must already be granted, with the app on screen. */
    fun start() {
        if (_live.value.listening || _live.value.startingUp) return
        _live.value = Live(startingUp = true)
        ContextCompat.startForegroundService(context, Intent(context, SnoreService::class.java))
    }

    fun stop() {
        if (!_live.value.listening && !_live.value.startingUp) return
        context.startService(Intent(context, SnoreService::class.java).setAction(SnoreService.ACTION_STOP))
    }

    /** Deletes the history, apart from the night being listened to. */
    fun clearHistory() {
        val keep = if (session != null) listOfNotNull(_nights.value.lastOrNull()) else emptyList()
        _nights.value = keep
        save()
    }

    internal fun onListening(startMs: Long, modelReady: Boolean) {
        val night = _settings.value
        session = night
        beds.keepConnected(night.side, KEEP_REASON)
        val newResponder = SnoreResponder(scope, night, System::currentTimeMillis, bedsForResponder, ::record)
        responder = newResponder
        newResponder.start()
        watchers = listOf(
            scope.launch { newResponder.responses.collect { n -> _live.update { it.copy(responses = n) } } },
            scope.launch { newResponder.nextPossible.collect { at -> _live.update { it.copy(nextResponseAt = at) } } },
        )
        _nights.update { it + SnoreNight(startMs, null, night.side, night.response.label) }
        save()
        _live.update { Live(listening = true, since = startMs, modelReady = modelReady, responses = it.responses, nextResponseAt = it.nextResponseAt) }
    }

    internal fun onLevel(levelDb: Double, backgroundDb: Double) {
        _live.update { it.copy(levelDb = levelDb, backgroundDb = backgroundDb) }
    }

    internal fun onEvents(events: List<SnoreDetector.Event>) {
        for (event in events) {
            responder?.onEvent(event)
            when (event) {
                is SnoreDetector.Sound -> _live.update { it.copy(snores = it.snores + 1) }
                is SnoreDetector.SnoringStarted -> _live.update { it.copy(snoring = true) }
                is SnoreDetector.SnoringEnded -> {
                    _live.update { it.copy(snoring = false, episodes = it.episodes + 1) }
                    updateTonight {
                        it.copy(episodes = it.episodes + SnoreEpisode(event.startMs, event.endMs, event.snores, event.peakDb.toInt()))
                    }
                }
            }
        }
    }

    internal fun onStopped(endMs: Long, lastSnoring: SnoreDetector.SnoringEnded?, problem: String?) {
        lastSnoring?.let { onEvents(listOf(it)) }
        responder?.stop()
        responder = null
        watchers.forEach { it.cancel() }
        watchers = emptyList()
        session?.let { beds.stopKeepingConnected(it.side, KEEP_REASON) }
        if (session != null) updateTonight { it.copy(end = endMs) }
        session = null
        _live.value = Live(problem = problem)
    }

    /** Listening never started. */
    internal fun onFailed(problem: String) {
        _live.value = Live(problem = problem)
    }

    private fun record(action: SnoreAction) = updateTonight { it.copy(actions = it.actions + action) }

    private fun updateTonight(change: (SnoreNight) -> SnoreNight) {
        val nights = _nights.value
        if (nights.isEmpty()) return
        _nights.value = nights.dropLast(1) + change(nights.last())
        save()
    }

    private fun save() {
        val snapshot = _nights.value
        scope.launch(Dispatchers.IO) { saving.withLock { log.save(snapshot) } }
    }

    /** Moves go through the controller, to the one bed the settings name, whatever is selected. */
    private val bedsForResponder = object : SnoreResponder.Beds {
        override fun name(side: Side) = beds.slots.value.getValue(side).name

        override suspend fun press(side: Side, code: Int) = withBed(side) { beds.controller.tapOn(side, code) }

        override suspend fun move(side: Side, code: Int, label: String, durationMs: Long) =
            withBed(side) { beds.controller.moveOn(side, code, label, durationMs) }

        private suspend fun withBed(side: Side, act: suspend () -> AutoResult): String? {
            val name = name(side)
            if (!beds.slots.value.getValue(side).isSetUp) return "$name isn't set up"
            if (!beds.awaitConnected(side, CONNECT_WAIT_MS)) return "$name wasn't reachable"
            return when (act()) {
                AutoResult.DONE -> null
                AutoResult.BUSY -> "The remote was in use"
                AutoResult.NOT_CONNECTED -> "$name wasn't reachable"
                AutoResult.INTERRUPTED -> "$name stopped before it finished"
            }
        }
    }

    private fun loadSettings(): SnoreSettings {
        val defaults = SnoreSettings()
        fun <T : Enum<T>> enum(key: String, fallback: T, values: Array<T>): T =
            prefs.getString(key, null)?.let { name -> values.firstOrNull { it.name == name } } ?: fallback
        return SnoreSettings(
            side = enum("side", defaults.side, Side.entries.toTypedArray()),
            response = enum("response", defaults.response, SnoreResponse.entries.toTypedArray()),
            raiseSeconds = prefs.getInt("raiseSeconds", defaults.raiseSeconds),
            lowerAfterQuietMin = prefs.getInt("lowerAfterQuietMin", defaults.lowerAfterQuietMin),
            startDelayMin = prefs.getInt("startDelayMin", defaults.startDelayMin),
            cooldownMin = prefs.getInt("cooldownMin", defaults.cooldownMin),
            maxResponses = prefs.getInt("maxResponses", defaults.maxResponses),
            sensitivity = enum("sensitivity", defaults.sensitivity, Sensitivity.entries.toTypedArray()),
        )
    }

    private companion object {
        const val CONNECT_WAIT_MS = 30_000L
        const val KEEP_REASON = "snore"
    }
}
