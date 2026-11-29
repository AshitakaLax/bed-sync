package app.bedsync.quick

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.bedsync.BedSyncApp
import app.bedsync.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs the tiles' and the widget's actions while the app is closed. Android only lets an app use
 * Bluetooth in the background from a foreground service, so each press starts this one: it connects
 * the beds, sends the action, and lets go of them a few seconds after the last press. Most presses
 * finish before Android would show its notification.
 */
class QuickActionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val oneAtATime = Mutex()
    private var finishing: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.getStringExtra(EXTRA_ACTION)?.let { name -> QuickAction.entries.firstOrNull { it.name == name } }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(action), foregroundType())
        } catch (e: RuntimeException) {
            // Not allowed here: do it without the service, as long as Android lets the app run.
            if (action != null) runInApp(applicationContext, action)
            stopSelf()
            return START_NOT_STICKY
        }
        if (action == null) {
            finishSoon()
            return START_NOT_STICKY
        }
        finishing?.cancel()
        scope.launch {
            oneAtATime.withLock { report(applicationContext, action, app().beds.runQuickAction(action)) }
            finishSoon()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        app().beds.endQuickActions()
        super.onDestroy()
    }

    /** Keeps the beds connected a little longer, for a follow-up press such as STOP, then lets go. */
    private fun finishSoon() {
        finishing?.cancel()
        finishing = scope.launch {
            delay(LINGER_MS)
            if (oneAtATime.isLocked) return@launch
            app().beds.endQuickActions()
            ServiceCompat.stopForeground(this@QuickActionService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun app() = application as BedSyncApp

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0

    private fun notification(action: QuickAction?): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Quick controls", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while a tile or the widget reaches the beds"
                },
            )
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile_flat)
            .setContentTitle("Bed Sync")
            .setContentText(if (action == null) "Reaching the beds…" else "Sending ${action.label}…")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    companion object {
        private const val EXTRA_ACTION = "action"
        private const val CHANNEL = "quick"
        private const val NOTIFICATION_ID = 2
        private const val LINGER_MS = 8_000L

        fun intent(context: Context, action: QuickAction): Intent =
            Intent(context, QuickActionService::class.java).putExtra(EXTRA_ACTION, action.name)

        /** For the widget's buttons: a press starts this service, which Android allows from a widget. */
        fun pendingIntent(context: Context, action: QuickAction): PendingIntent = PendingIntent.getForegroundService(
            context,
            action.ordinal,
            intent(context, action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Runs [action] from a tile: through this service if Android allows it, in the app if not. */
        fun start(context: Context, action: QuickAction) {
            try {
                ContextCompat.startForegroundService(context, intent(context, action))
            } catch (e: IllegalStateException) {
                runInApp(context.applicationContext, action)
            }
        }

        private fun runInApp(context: Context, action: QuickAction) {
            val beds = (context.applicationContext as BedSyncApp).beds
            beds.scope.launch {
                report(context, action, beds.runQuickAction(action))
                delay(LINGER_MS)
                beds.endQuickActions()
            }
        }

        /** Says how it went: on the widget, and in a toast if it failed. */
        private fun report(context: Context, action: QuickAction, problem: String?) {
            val beds = (context.applicationContext as BedSyncApp).beds
            BedWidget.refresh(context, problem ?: action.done(beds.describe(beds.quickTargets(action))))
            if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
        }
    }
}
