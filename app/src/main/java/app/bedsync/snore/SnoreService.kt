package app.bedsync.snore

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.bedsync.BedSyncApp
import app.bedsync.MainActivity
import app.bedsync.R
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Listens to the microphone through the night, with a notification to show it and to stop it.
 * The sound is analysed as it arrives and never stored.
 */
class SnoreService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val monitor get() = (application as BedSyncApp).snore

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            listening?.cancel() ?: stopSelf()
            return START_NOT_STICKY
        }
        if (listening != null) return START_NOT_STICKY
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            monitor.onFailed("Allow the microphone to listen for snoring.")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), foregroundTypes())
        } catch (e: RuntimeException) {
            // Android refuses when the app isn't on screen, or a permission is missing.
            monitor.onFailed("Android didn't allow listening. Open the app and try again.")
            stopSelf()
            return START_NOT_STICKY
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BedSync:snore")
            .apply { acquire(MAX_NIGHT_MS) }
        listening = scope.launch { listen() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private suspend fun listen() {
        val settings = monitor.settings.value
        val classifier = withContext(Dispatchers.IO) { YamnetClassifier.load(this@SnoreService) }
        val detector = SnoreDetector(settings.sensitivity, classifier)
        val recorder = openRecorder()
        if (recorder == null) {
            classifier?.close()
            monitor.onFailed("Couldn't use the microphone. Another app may be using it.")
            finish()
            return
        }
        val started = System.currentTimeMillis()
        monitor.onListening(started, modelReady = classifier != null)
        var problem: String? = null
        try {
            withContext(Dispatchers.IO) {
                val frame = ShortArray(detector.frameSize)
                var samples = 0L
                var frames = 0
                recorder.startRecording()
                while (true) {
                    ensureActive()
                    var filled = 0
                    while (filled < frame.size) {
                        val read = recorder.read(frame, filled, frame.size - filled)
                        if (read < 0) throw IOException("AudioRecord.read returned $read")
                        filled += read
                    }
                    val time = started + samples * 1000 / SnoreDetector.SAMPLE_RATE
                    samples += frame.size
                    val events = detector.process(frame, time)
                    if (events.isNotEmpty()) scope.launch { monitor.onEvents(events) }
                    if (++frames % LEVEL_EVERY_FRAMES == 0) {
                        val level = detector.levelDb
                        val background = detector.backgroundDb
                        scope.launch { monitor.onLevel(level, background) }
                    }
                }
            }
        } catch (e: IOException) {
            problem = "The microphone stopped working."
        } finally {
            recorder.stop()
            recorder.release()
            classifier?.close()
            val end = System.currentTimeMillis()
            monitor.onStopped(end, detector.finish(end), problem)
            finish()
        }
    }

    private fun finish() {
        listening = null
        wakeLock?.takeIf { it.isHeld }?.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Prefers the source tuned for speech recognition, which on most phones skips automatic gain. */
    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        val rate = SnoreDetector.SAMPLE_RATE
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // A second of buffer, so a slow moment for the snore model never loses sound.
        val buffer = maxOf(minimum, rate * 2)
        for (source in listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val recorder = try {
                AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buffer)
            } catch (e: RuntimeException) {
                null
            }
            if (recorder?.state == AudioRecord.STATE_INITIALIZED) return recorder
            recorder?.release()
        }
        return null
    }

    private fun foregroundTypes(): Int = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        else -> 0
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Listening for snoring", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Bed Sync listens for snoring"
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SnoreService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val settings = monitor.settings.value
        val bed = (application as BedSyncApp).beds.slots.value.getValue(settings.side).name
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_snore)
            .setContentTitle("Listening for snoring")
            .setContentText("Moves $bed when it hears snoring. Nothing is recorded.")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val ACTION_STOP = "app.bedsync.snore.STOP"
        private const val CHANNEL = "snore"
        private const val NOTIFICATION_ID = 1
        private const val LEVEL_EVERY_FRAMES = 4

        /** The wake lock lets go by itself after this, in case Stop is never pressed. */
        private const val MAX_NIGHT_MS = 14 * 60 * 60 * 1000L
    }
}
