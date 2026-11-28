package app.bedsync.snore

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

enum class Sensitivity(
    val label: String,
    internal val marginDb: Double,
    internal val snoresToConfirm: Int,
    internal val minSnoringScore: Float,
) {
    LOW("Low", 14.0, 5, 0.4f),
    MEDIUM("Medium", 10.0, 4, 0.25f),
    HIGH("High", 7.0, 3, 0.15f),
}

/** Says how much a stretch of audio sounds like snoring, from 0 to 1. */
fun interface SnoreClassifier {
    /** [window] holds [WINDOW_SAMPLES] samples from -1 to 1 that started at [startMs]. */
    fun snoringScore(window: FloatArray, startMs: Long): Float

    companion object {
        /** 0.975 s at 16 kHz, the window YAMNet takes. */
        const val WINDOW_SAMPLES = 15_600
    }
}

/**
 * Hears snoring in microphone audio.
 *
 * Snoring is a run of loud sounds, each a quarter of a second to three seconds long, that come
 * back with every breath: 2 to 10 seconds apart, at a fairly steady pace and length. A sound is a
 * candidate when it is louder than the room's background by the sensitivity's margin and enough of
 * its energy is below about 2 kHz, which a hiss's is not. The [classifier] then listens to the
 * second around it, and only a sound it calls snoring counts. Without a classifier every candidate
 * counts, which music can fool.
 *
 * Feed it 50 ms frames of 16-bit mono audio with [process]. It keeps only the last two seconds.
 */
class SnoreDetector(
    private val sensitivity: Sensitivity = Sensitivity.MEDIUM,
    private val classifier: SnoreClassifier? = null,
) {
    sealed interface Event {
        val timeMs: Long
    }

    /** One snore. */
    data class Sound(override val timeMs: Long, val durationMs: Long, val peakDb: Double) : Event

    /** Enough snores in a steady rhythm: the person is snoring. [startMs] is when the first began. */
    data class SnoringStarted(override val timeMs: Long, val startMs: Long, val snores: Int) : Event

    /** No snore for [QUIET_ENDS_SNORING_MS], or listening stopped. */
    data class SnoringEnded(
        override val timeMs: Long,
        val startMs: Long,
        val endMs: Long,
        val snores: Int,
        val peakDb: Double,
    ) : Event

    /** Samples in one frame: 50 ms. */
    val frameSize: Int = SAMPLE_RATE / FRAMES_PER_SECOND
    private val frameMs = 1000L / FRAMES_PER_SECOND

    /** Loudness of the last frame, in dB relative to full scale. */
    var levelDb: Double = SILENCE_DB
        private set

    /** The room's background loudness, which slowly follows steady noise such as a fan. */
    var backgroundDb: Double = SILENCE_DB
        private set

    val snoring: Boolean get() = episode != null

    private val dcAlpha = 1 - exp(-2 * PI * 30 / SAMPLE_RATE)
    private val lowAlpha = 1 - exp(-2 * PI * LOW_BAND_HZ / SAMPLE_RATE)
    private var dc = 0.0
    private var low1 = 0.0
    private var low2 = 0.0
    private var lowShare = 0.0
    private var started = false

    // The last two seconds, for the classifier.
    private val history = FloatArray(HISTORY_SAMPLES)
    private var samplesSeen = 0L
    private var frameStartSample = 0L
    private var frameStartMs = 0L

    private var soundStart: Long? = null
    private var soundEnd = 0L
    private var soundPeak = SILENCE_DB
    private var soundPeakSample = 0L
    private var soundTooLong = false
    private var quietFrames = 0

    private class Snore(val startMs: Long, val durationMs: Long, val peakDb: Double)

    /** Recent snores that might be the start of snoring. */
    private val pace = ArrayDeque<Snore>()

    /** Sounds since the last snore in [pace] that came too soon or weren't snores; one per breath is fine. */
    private var extras = 0

    private class Episode(val startMs: Long, var snores: Int, var peakDb: Double, var lastStartMs: Long, var lastEndMs: Long)

    private var episode: Episode? = null

    /** Analyses one frame that starts at [timeMs] and returns what it completed. */
    fun process(frame: ShortArray, timeMs: Long): List<Event> {
        val events = mutableListOf<Event>()
        frameStartSample = samplesSeen
        frameStartMs = timeMs
        analyse(frame)
        val loud = levelDb >= backgroundDb + sensitivity.marginDb && levelDb >= MIN_SOUND_DB && lowShare >= MIN_LOW_SHARE
        followBackground()
        val frameEnd = timeMs + frameMs
        val start = soundStart
        if (loud) {
            if (start == null) {
                soundStart = timeMs
                soundPeak = levelDb
                soundPeakSample = frameStartSample
                soundTooLong = false
            } else {
                if (levelDb > soundPeak) {
                    soundPeak = levelDb
                    soundPeakSample = frameStartSample
                }
                if (frameEnd - start > MAX_SOUND_MS) soundTooLong = true
            }
            soundEnd = frameEnd
            quietFrames = 0
        } else if (start != null && ++quietFrames > MAX_GAP_FRAMES) {
            finishSound(start, events)
        }
        val current = episode
        if (current != null && soundStart == null && timeMs - current.lastEndMs > QUIET_ENDS_SNORING_MS) {
            events += end(current, timeMs)
        }
        return events
    }

    /** Ends any snoring in progress, for when listening stops at [timeMs]. */
    fun finish(timeMs: Long): SnoringEnded? = episode?.let { end(it, timeMs) }

    private fun analyse(frame: ShortArray) {
        var total = 0.0
        var low = 0.0
        for (sample in frame) {
            val x = sample / 32768.0
            history[(samplesSeen++ % HISTORY_SAMPLES).toInt()] = x.toFloat()
            dc += dcAlpha * (x - dc)
            val y = x - dc
            low1 += lowAlpha * (y - low1)
            low2 += lowAlpha * (low1 - low2)
            total += y * y
            low += low2 * low2
        }
        val rms = sqrt(total / frame.size)
        levelDb = if (rms > 1e-5) 20 * log10(rms) else SILENCE_DB
        lowShare = if (total > 0) low / total else 0.0
    }

    /** Falls quickly to quieter levels and rises slowly, so short sounds barely move it. */
    private fun followBackground() {
        if (!started) {
            backgroundDb = levelDb
            started = true
            return
        }
        val rate = if (levelDb < backgroundDb) BACKGROUND_FALL else BACKGROUND_RISE
        backgroundDb += (levelDb - backgroundDb) * rate
    }

    private fun finishSound(start: Long, events: MutableList<Event>) {
        soundStart = null
        val duration = soundEnd - start
        when {
            // Talk, music or TV: whatever rhythm was building is broken.
            soundTooLong || duration > MAX_SOUND_MS -> {
                pace.clear()
                extras = 0
            }
            duration < MIN_SOUND_MS -> Unit
            isSnore() -> {
                events += Sound(start, duration, soundPeak)
                snore(Snore(start, duration, soundPeak), soundEnd, events)
            }
            else -> notSnore()
        }
    }

    /** Asks the classifier about the second of audio centred on the sound's loudest moment. */
    private fun isSnore(): Boolean {
        val check = classifier ?: return true
        val window = SnoreClassifier.WINDOW_SAMPLES
        val newest = samplesSeen
        var first = soundPeakSample + frameSize / 2 - window / 2
        first = first.coerceAtMost(newest - window).coerceAtLeast(maxOf(0L, newest - HISTORY_SAMPLES))
        val samples = FloatArray(window) { i ->
            val index = first + i
            if (index < newest) history[(index % HISTORY_SAMPLES).toInt()] else 0f
        }
        val startMs = frameStartMs + (first - frameStartSample) * 1000 / SAMPLE_RATE
        return check.snoringScore(samples, startMs) >= sensitivity.minSnoringScore
    }

    private fun notSnore() {
        if (episode == null && pace.isNotEmpty() && ++extras > 1) {
            pace.clear()
            extras = 0
        }
    }

    private fun snore(snore: Snore, endMs: Long, events: MutableList<Event>) {
        val current = episode
        if (current != null) {
            if (snore.startMs - current.lastStartMs >= MIN_PACE_MS) {
                current.snores++
                current.lastStartMs = snore.startMs
            }
            current.peakDb = max(current.peakDb, snore.peakDb)
            current.lastEndMs = endMs
            return
        }
        val last = pace.lastOrNull()
        when {
            last == null -> pace.addLast(snore)
            snore.startMs - last.startMs < MIN_PACE_MS -> {
                // One extra sound per breath is fine (some people snore out as well as in); more is talk.
                if (++extras > 1) {
                    pace.clear()
                    pace.addLast(snore)
                    extras = 0
                }
                return
            }
            snore.startMs - last.startMs > MAX_PACE_MS -> {
                pace.clear()
                pace.addLast(snore)
                extras = 0
            }
            else -> {
                pace.addLast(snore)
                extras = 0
            }
        }
        val needed = sensitivity.snoresToConfirm
        while (pace.size > needed) pace.removeFirst()
        if (pace.size == needed && steady(pace)) {
            val first = pace.first()
            episode = Episode(first.startMs, needed, pace.maxOf { it.peakDb }, snore.startMs, endMs)
            events += SnoringStarted(endMs, first.startMs, needed)
            pace.clear()
            extras = 0
        }
    }

    /** Snores keep a steady pace and a similar length; the sounds of talk vary in both. */
    private fun steady(sounds: ArrayDeque<Snore>): Boolean {
        val gaps = sounds.zipWithNext { a, b -> b.startMs - a.startMs }
        val lengths = sounds.map { it.durationMs }
        return gaps.max() <= gaps.min() * MAX_PACE_RATIO && lengths.max() <= lengths.min() * MAX_LENGTH_RATIO
    }

    private fun end(current: Episode, timeMs: Long): SnoringEnded {
        episode = null
        pace.clear()
        extras = 0
        return SnoringEnded(timeMs, current.startMs, current.lastEndMs, current.snores, current.peakDb)
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAMES_PER_SECOND = 20
        const val SILENCE_DB = -100.0

        /** Snoring that stops for this long has ended. */
        const val QUIET_ENDS_SNORING_MS = 40_000L

        private const val HISTORY_SAMPLES = 2 * SAMPLE_RATE

        // Through this filter, nine in ten loud moments of two real snorers kept 38% and 93% of
        // their energy below 2 kHz; white noise kept 20%.
        private const val LOW_BAND_HZ = 2_000.0
        private const val MIN_LOW_SHARE = 0.3
        private const val MIN_SOUND_DB = -65.0
        private const val MIN_SOUND_MS = 250L
        private const val MAX_SOUND_MS = 3_000L
        private const val MAX_GAP_FRAMES = 3
        private const val MIN_PACE_MS = 2_000L
        private const val MAX_PACE_MS = 10_000L
        private const val MAX_PACE_RATIO = 2.0

        // Real snores in a recording of a man snoring ran from 0.55 s to 1.25 s.
        private const val MAX_LENGTH_RATIO = 2.5
        private const val BACKGROUND_FALL = 0.3
        private const val BACKGROUND_RISE = 0.003
    }
}
