package pt.tut.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import pt.tut.core.*
import java.time.LocalDateTime

/** Widget do ecrã inicial: mostra o percurso sugerido (ou as próximas partidas da paragem favorita). */
class SuggestionWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        SuggestionWorker.runNow(context)
    }

    override fun onEnabled(context: Context) {
        SuggestionWorker.schedule(context)
        SuggestionWorker.runNow(context)
    }

    companion object {
        private fun setLineColors(views: RemoteViews, hex: String?) {
            val c = runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0xFF1565C0.toInt())
            views.setInt(R.id.widget_line, "setBackgroundColor", c)
            val lum = android.graphics.Color.luminance(c)
            views.setTextColor(R.id.widget_line, if (lum > 0.5f) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }

        fun updateAll(ctx: Context, data: TransitData, store: UserStore, s: Suggestion?, now: LocalDateTime) {
            val manager = AppWidgetManager.getInstance(ctx)
            val ids = manager.getAppWidgetIds(ComponentName(ctx, SuggestionWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(ctx.packageName, R.layout.widget_suggestion)
            val nowMin = now.hour * 60 + now.minute
            val j = s?.journey
            if (s != null && j != null) {
                val line = data.lines[j.legs.first().trip.lineId]
                views.setTextViewText(R.id.widget_title, "Para ${s.destName}")
                views.setTextViewText(R.id.widget_line, line?.shortName ?: "")
                setLineColors(views, line?.color)
                views.setTextViewText(R.id.widget_main, "${formatTime(j.departure)} · ${data.stops[j.boardingStopId]?.name ?: ""}")
                val wait = j.leaveAt - nowMin
                views.setTextViewText(R.id.widget_sub,
                    (if (wait <= 0) "Sair já" else if (wait <= 90) "Sair daqui a $wait min" else "Sair às ${formatTime(j.leaveAt)}") +
                        " · chega ${formatTime(j.arriveAt)}" + if (j.transfers > 0) " · 1 mudança" else "")
            } else {
                // Sem sugestão: próxima partida da primeira paragem favorita
                val fav = store.data.value.favoriteStopIds.firstNotNullOfOrNull { data.stops[it] }
                val dep = fav?.let { Planner(data).nextDepartures(it.id, ServiceCalendar.dayType(now.toLocalDate()), nowMin, 1).firstOrNull() }
                views.setTextViewText(R.id.widget_title, fav?.name ?: "TUT Torres Vedras")
                if (dep != null) {
                    val line = data.lines[dep.trip.lineId]
                    views.setTextViewText(R.id.widget_line, line?.shortName ?: "")
                    setLineColors(views, line?.color)
                    views.setTextViewText(R.id.widget_main, "${formatTime(dep.time)} · ${dep.trip.headsign}")
                    views.setTextViewText(R.id.widget_sub, "daqui a ${dep.time - nowMin} min")
                } else {
                    views.setTextViewText(R.id.widget_line, "")
                    views.setTextViewText(R.id.widget_main, "Sem sugestão agora")
                    views.setTextViewText(R.id.widget_sub, "Toque para abrir a app")
                }
            }
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            manager.updateAppWidget(ids, views)
        }
    }
}
