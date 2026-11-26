package de.example.zeittracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.LocalDate

/**
 * Reagiert nur auf Fingertipp. Kein Timer, kein Hintergrunddienst:
 * Der Receiver laeuft kurz, schreibt die Zeit und beendet sich wieder.
 */
class TimeWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, build(context)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_IN -> { Store(context).clockIn(); refresh(context) }
            ACTION_OUT -> { Store(context).clockOut(); refresh(context) }
            else -> super.onReceive(context, intent)
        }
    }

    companion object {
        const val ACTION_IN = "de.example.zeittracker.IN"
        const val ACTION_OUT = "de.example.zeittracker.OUT"

        fun refresh(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, TimeWidget::class.java))
            ids.forEach { mgr.updateAppWidget(it, build(context)) }
        }

        private fun pending(context: Context, action: String) = PendingIntent.getBroadcast(
            context, action.hashCode(),
            Intent(context, TimeWidget::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun build(context: Context): RemoteViews {
            val snap = Store(context).snapshot()
            val running = snap.work.firstOrNull { it.end == null }
            val openBreak = snap.breaks.firstOrNull { it.end == null }
            val lastEnd = snap.work.firstOrNull()?.end

            val status = when {
                openBreak != null -> "Pause seit ${openBreak.start.toTime()}"
                running != null -> "Eingestempelt seit ${running.start.toTime()}"
                lastEnd != null && lastEnd.toDate() == LocalDate.now(zone) -> "Aus seit ${lastEnd.toTime()}"
                else -> "Nicht eingestempelt"
            }

            val v = RemoteViews(context.packageName, R.layout.widget)
            v.setTextViewText(R.id.status, status)
            v.setInt(R.id.btn_in, "setBackgroundResource",
                if (running == null) R.drawable.bg_green else R.drawable.bg_grey)
            v.setInt(R.id.btn_out, "setBackgroundResource",
                if (running != null) R.drawable.bg_red else R.drawable.bg_grey)
            v.setOnClickPendingIntent(R.id.btn_in, pending(context, ACTION_IN))
            v.setOnClickPendingIntent(R.id.btn_out, pending(context, ACTION_OUT))
            v.setOnClickPendingIntent(
                R.id.status,
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            return v
        }
    }
}
