package de.zeiterfassung

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.Toast

/**
 * Homescreen-Widget mit zwei Knöpfen. Ein Tipp speichert sofort einen Zeitstempel –
 * kein Service, kein Hintergrund-Timer, keine periodischen Updates.
 */
class StampWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        mgr.updateAppWidget(ids, views(ctx))
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val type = when (intent.action) {
            ACTION_IN -> Stamp.IN
            ACTION_OUT -> Stamp.OUT
            else -> return
        }
        val ts = System.currentTimeMillis()
        Db.get(ctx).add(ts, type)
        Toast.makeText(ctx, Fmt.toast(type, ts), Toast.LENGTH_SHORT).show()
        refreshAll(ctx)
    }

    companion object {
        private const val ACTION_IN = "de.zeiterfassung.STAMP_IN"
        private const val ACTION_OUT = "de.zeiterfassung.STAMP_OUT"

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, StampWidget::class.java))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, views(ctx))
        }

        private fun views(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_stamp)
            v.setOnClickPendingIntent(R.id.wIn, broadcast(ctx, ACTION_IN, 1))
            v.setOnClickPendingIntent(R.id.wOut, broadcast(ctx, ACTION_OUT, 2))
            v.setOnClickPendingIntent(
                R.id.wLast,
                PendingIntent.getActivity(
                    ctx, 3,
                    Intent(ctx, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_EDIT_LAST, true)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            val last = Db.get(ctx).last()
            v.setTextViewText(
                R.id.wLast,
                if (last == null) "Noch keine Stempel"
                else "Zuletzt: ${Fmt.type(last.type)} ${Fmt.timeRel(last.ts)}  ✎"
            )
            return v
        }

        private fun broadcast(ctx: Context, action: String, req: Int): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, req,
                Intent(ctx, StampWidget::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}
