package app.bedsync

import app.bedsync.snore.SnoreClassifier
import app.bedsync.snore.SnoreDetector
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The detector on real recordings, when there are some to hand: run with
 * `-PsnoreRecordings=<dir>`. The folder holds raw 16 kHz mono 16-bit little-endian audio:
 * `snore-*.raw` must be heard as snoring and `other-*.raw` must not. To make one:
 * `ffmpeg -i in.ogg -ac 1 -ar 16000 -f s16le snore-name.raw`.
 *
 * YAMNet can't run on the JVM, so its scores come from a `<name>.snoring` file beside each
 * recording: the Snoring score of the 0.975 s window starting every 0.25 s, one per line. Without
 * one, the detector runs without a classifier.
 */
class SnoreRecordingsTest {
    @Test
    fun recordings() {
        val dir = System.getProperty("snoreRecordings")?.let(::File)
        assumeTrue("no -PsnoreRecordings folder given", dir != null && dir.isDirectory)
        val files = dir!!.listFiles { f -> f.name.endsWith(".raw") }.orEmpty().sortedBy { it.name }
        assumeTrue("no .raw files in $dir", files.isNotEmpty())
        val wrong = files.filter { file ->
            val scores = File(file.path.removeSuffix(".raw") + ".snoring").takeIf { it.exists() }?.readLines()?.map { it.toFloat() }
            val heard = heardSnoring(file, scores)
            val expected = file.name.startsWith("snore-")
            val how = if (scores == null) "rules only" else "with YAMNet"
            println("${file.name} ($how): ${if (heard.isEmpty()) "no snoring" else heard.joinToString()} (expected ${if (expected) "snoring" else "none"})")
            heard.isNotEmpty() != expected
        }
        assertTrue("wrong for ${wrong.map { it.name }}", wrong.isEmpty())
    }

    private fun heardSnoring(file: File, scores: List<Float>?): List<String> {
        val classifier = scores?.let {
            SnoreClassifier { _, startMs -> it[(startMs / 250.0).roundToInt().coerceIn(0, it.lastIndex)] }
        }
        val samples = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val detector = SnoreDetector(classifier = classifier)
        val frame = ShortArray(detector.frameSize)
        val found = mutableListOf<String>()
        var offset = 0
        while (samples.remaining() >= frame.size) {
            samples.get(frame)
            for (event in detector.process(frame, offset * 1000L / SnoreDetector.SAMPLE_RATE)) {
                when (event) {
                    is SnoreDetector.SnoringStarted -> found += "started at %.1f s".format(event.timeMs / 1000.0)
                    is SnoreDetector.SnoringEnded -> found += "ended after ${event.snores} snores"
                    is SnoreDetector.Sound -> Unit
                }
            }
            offset += frame.size
        }
        return found
    }
}
