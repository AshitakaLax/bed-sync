package app.bedsync.snore

import android.content.Context
import android.util.Log
import java.io.Closeable
import java.io.FileInputStream
import java.nio.channels.FileChannel
import org.tensorflow.lite.Interpreter

/**
 * Google's YAMNet sound classifier (Apache License 2.0), which knows 521 kinds of sound,
 * snoring among them. It takes 0.975 s of 16 kHz audio and scores every kind from 0 to 1.
 */
class YamnetClassifier private constructor(private val interpreter: Interpreter) : SnoreClassifier, Closeable {
    private val scores = Array(1) { FloatArray(CLASSES) }

    override fun snoringScore(window: FloatArray, startMs: Long): Float = try {
        interpreter.run(window, scores)
        scores[0][SNORING]
    } catch (e: RuntimeException) {
        // A broken model must not stop listening; this sound just doesn't count.
        Log.w(TAG, "YAMNet failed", e)
        0f
    }

    override fun close() = interpreter.close()

    companion object {
        private const val TAG = "YamnetClassifier"
        private const val MODEL = "yamnet.tflite"
        private const val CLASSES = 521

        /** "Snoring" in YAMNet's AudioSet class list. */
        private const val SNORING = 38

        /** Loads the model from the APK, or returns null if this phone can't run it. */
        fun load(context: Context): YamnetClassifier? = try {
            val model = context.assets.openFd(MODEL).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
            YamnetClassifier(Interpreter(model, Interpreter.Options().setNumThreads(2)))
        } catch (e: Throwable) {
            Log.w(TAG, "Couldn't load YAMNet", e)
            null
        }
    }
}
