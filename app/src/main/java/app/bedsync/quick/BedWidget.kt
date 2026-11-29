package app.bedsync.quick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.bedsync.BedSyncApp
import app.bedsync.MainActivity
import app.bedsync.R

/** The home-screen widget: Flat, Zero G, light and STOP, and a line saying which beds they move. */
class BedWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context, status = null))
    }

    companion object {
        /** Redraws every Bed Sync widget, with [status] in place of the usual line if given. */
        fun refresh(context: Context, status: String? = null) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, BedWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context, status))
        }

        fun views(context: Context, status: String?): RemoteViews {
            val beds = (context.applicationContext as BedSyncApp).beds
            val line = status ?: "Bed Sync · ${beds.describe(beds.quickTargets(QuickAction.FLAT))}"
            return RemoteViews(context.packageName, R.layout.widget_bed).apply {
                setTextViewText(R.id.widget_status, line)
                setOnClickPendingIntent(
                    R.id.widget_status,
                    PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
                )
                setOnClickPendingIntent(R.id.widget_flat, QuickActionService.pendingIntent(context, QuickAction.FLAT))
                setOnClickPendingIntent(R.id.widget_zero_g, QuickActionService.pendingIntent(context, QuickAction.ZERO_G))
                setOnClickPendingIntent(R.id.widget_light, QuickActionService.pendingIntent(context, QuickAction.LIGHT))
                setOnClickPendingIntent(R.id.widget_stop, QuickActionService.pendingIntent(context, QuickAction.STOP))
            }
        }
    }
}
