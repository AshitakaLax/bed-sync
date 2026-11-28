package app.bedsync

import app.bedsync.snore.Sensitivity
import app.bedsync.snore.SnoreClassifier
import app.bedsync.snore.SnoreDetector
import app.bedsync.snore.SnoreDetector.SnoringEnded
import app.bedsync.snore.SnoreDetector.SnoringStarted
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The detector on made-up sounds: what should and should not count as snoring. */
class SnoreDetectorTest {
    private val rate = SnoreDetector.SAMPLE_RATE

    /** Builds [seconds] of audio: quiet room noise plus whatever [sound] adds at each moment. */
    private fun audio(seconds: Double, noise: Double = 0.002, seed: Int = 1, sound: (Double) -> Double): ShortArray {
        val random = Random(seed)
        return ShortArray((seconds * rate).toInt()) { i ->
            val t = i.toDouble() / rate
            val x = sound(t) + noise * (random.nextDouble() * 2 - 1) * 1.7
            (x.coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
        }
    }

    /** A low, rough sound like a snore: a 110 Hz buzz and its overtones, swelling and fading. */
    private fun snore(t: Double, start: Double, length: Double, amplitude: Double = 0.12): Double {
        if (t < start || t > start + length) return 0.0
        val envelope = sin(PI * (t - start) / length)
        return envelope * amplitude * (1..5).sumOf { k -> sin(2 * PI * 110 * k * t) / k }
    }

    private fun snoring(t: Double, from: Double, every: Double, count: Int, length: Double = 1.0, amplitude: Double = 0.12): Double {
        if (t < from) return 0.0
        val n = ((t - from) / every).toInt()
        if (n >= count) return 0.0
        return snore(t, from + n * every, length, amplitude)
    }

    private fun run(
        samples: ShortArray,
        sensitivity: Sensitivity = Sensitivity.MEDIUM,
        classifier: SnoreClassifier? = null,
    ): List<SnoreDetector.Event> {
        val detector = SnoreDetector(sensitivity, classifier)
        val events = mutableListOf<SnoreDetector.Event>()
        var i = 0
        while (i + detector.frameSize <= samples.size) {
            events += detector.process(samples.copyOfRange(i, i + detector.frameSize), i * 1000L / rate)
            i += detector.frameSize
        }
        detector.finish(samples.size * 1000L / rate)?.let { events += it }
        return events
    }

    private fun List<SnoreDetector.Event>.started() = filterIsInstance<SnoringStarted>()

    @Test
    fun steadySnoringIsHeardAfterFourSnores() {
        val events = run(audio(20.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 5) })
        val started = events.started().single()
        // The fourth snore runs from 13 s to 14 s.
        assertTrue("confirmed at ${started.timeMs}", started.timeMs in 13_500L..14_500L)
        assertTrue("began at ${started.startMs}", started.startMs in 1_000L..1_500L)
        assertEquals(4, started.snores)
    }

    @Test
    fun sensitivityDecidesHowManySnoresAreNeeded() {
        val sound = audio(30.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 7) }
        assertEquals(3, run(sound, Sensitivity.HIGH).started().single().snores)
        assertEquals(5, run(sound, Sensitivity.LOW).started().single().snores)
    }

    @Test
    fun snoringEndsAfterFortyQuietSeconds() {
        val events = run(audio(90.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 6) })
        val ended = events.filterIsInstance<SnoringEnded>().single()
        assertEquals(6, ended.snores)
        // The last snore ends at 22 s; snoring is over 40 s later.
        assertTrue("last snore ended at ${ended.endMs}", ended.endMs in 21_500L..22_100L)
        assertTrue("ended at ${ended.timeMs}", ended.timeMs in 61_500L..62_500L)
    }

    @Test
    fun stoppingWhileSnoringClosesTheEpisode() {
        val events = run(audio(25.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 6) })
        assertEquals(1, events.filterIsInstance<SnoringEnded>().size)
    }

    @Test
    fun anOutBreathBetweenSnoresIsStillSnoring() {
        val events = run(
            audio(30.0) { t ->
                snoring(t, from = 1.0, every = 4.5, count = 6) + snoring(t, from = 2.6, every = 4.5, count = 6, length = 0.5, amplitude = 0.06)
            },
        )
        assertEquals(1, events.started().size)
    }

    @Test
    fun snoringOverAFanIsHeard() {
        val events = run(audio(40.0, noise = 0.01) { t -> snoring(t, from = 10.0, every = 4.0, count = 6, amplitude = 0.2) })
        assertEquals(1, events.started().size)
    }

    @Test
    fun quietSnoringBelowTheMarginIsIgnored() {
        // About 5 dB above the room: below the medium margin of 10 dB.
        val events = run(audio(30.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 7, amplitude = 0.0018) })
        assertTrue(events.isEmpty())
    }

    @Test
    fun talkIsNotSnoring() {
        // Syllables of a 140 Hz voice with bright overtones, with short pauses and longer breaks.
        val random = Random(7)
        val syllables = mutableListOf<Pair<Double, Double>>()
        var t = 1.0
        while (t < 58.0) {
            val length = 0.12 + random.nextDouble() * 0.25
            syllables += t to length
            t += length + 0.06 + random.nextDouble() * 0.2 + if (random.nextInt(8) == 0) 1.5 else 0.0
        }
        val events = run(
            audio(60.0) { time ->
                syllables.firstOrNull { (start, length) -> time >= start && time <= start + length }?.let { (start, length) ->
                    sin(PI * (time - start) / length) * 0.08 * (1..20).sumOf { k -> sin(2 * PI * 140 * k * time) / k }
                } ?: 0.0
            },
        )
        assertTrue(events.started().isEmpty())
    }

    @Test
    fun musicIsNotSnoring() {
        // A melody of low notes, a new one every 0.4 s, playing without a break.
        val scale = listOf(196.0, 220.0, 247.0, 262.0, 294.0, 330.0, 349.0, 392.0)
        val random = Random(5)
        val notes = List(150) { scale[random.nextInt(scale.size)] }
        val events = run(
            audio(60.0) { t ->
                val pitch = notes[(t / 0.4).toInt()]
                val swell = 0.8 + 0.2 * sin(2 * PI * 0.25 * t)
                swell * 0.05 * (1..4).sumOf { k -> sin(2 * PI * pitch * k * t) / k }
            },
        )
        assertTrue(events.started().isEmpty())
    }

    @Test
    fun knocksAtAnUnevenPaceAreNotSnoring() {
        val knocks = listOf(2.0, 4.5, 12.0, 14.5, 23.0, 25.5, 33.0)
        val events = run(
            audio(40.0) { t ->
                knocks.firstOrNull { t >= it && t <= it + 0.3 }?.let { start ->
                    sin(PI * (t - start) / 0.3) * 0.2 * sin(2 * PI * 80 * t)
                } ?: 0.0
            },
        )
        assertTrue(events.started().isEmpty())
    }

    @Test
    fun theClassifierCanVetoSnoring() {
        val sound = audio(25.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 6) }
        assertTrue(run(sound, classifier = { _, _ -> 0.1f }).isEmpty())
        assertEquals(1, run(sound, classifier = { _, _ -> 0.9f }).started().size)
    }

    @Test
    fun theClassifierHearsTheSecondAroundTheLoudestMoment() {
        val windows = mutableListOf<Pair<Long, Float>>()
        run(
            audio(25.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 5) },
            classifier = { window, startMs ->
                assertEquals(SnoreClassifier.WINDOW_SAMPLES, window.size)
                windows += startMs to window.maxOf { kotlin.math.abs(it) }
                1f
            },
        )
        assertEquals(5, windows.size)
        windows.forEachIndexed { n, (startMs, loudest) ->
            // Snore n peaks at 1.5 + 4n s, so its window starts about half a second before.
            val expected = 1_000L + 4_000L * n
            assertTrue("window $n starts at $startMs", startMs in expected - 100..expected + 100)
            assertTrue("window $n holds the snore", loudest > 0.1f)
        }
    }

    @Test
    fun soundsTheClassifierRejectsBreakTheRhythm() {
        // Snores at 1, 5, 9 ... s; the classifier rejects those at 9 and 13 s, so the rhythm restarts at 17 s.
        val events = run(
            audio(45.0) { t -> snoring(t, from = 1.0, every = 4.0, count = 10) },
            classifier = { _, startMs -> if (startMs in 8_000L..14_000L) 0f else 1f },
        )
        val started = events.started().single()
        assertTrue("began at ${started.startMs}", started.startMs in 17_000L..17_500L)
    }

    @Test
    fun aFanSwitchingOnIsNotSnoring() {
        val random = Random(3)
        val events = run(audio(80.0) { t -> if (t > 10) 0.03 * (random.nextDouble() * 2 - 1) else 0.0 })
        assertTrue(events.isEmpty())
    }
}
