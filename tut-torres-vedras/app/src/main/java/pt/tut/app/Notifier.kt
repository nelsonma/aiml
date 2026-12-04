package pt.tut.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import pt.tut.core.Suggestion
import pt.tut.core.TransitData
import pt.tut.core.formatTime
import java.time.LocalDateTime

/** Notificação "saia agora" para os percursos habituais. */
object Notifier {
    private const val CHANNEL = "leave_now"
    /** Avisar quando faltam até X minutos para sair. */
    const val LEAD_MIN = 20

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Hora de sair", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Avisa quando está na hora de sair para apanhar o autocarro habitual"
                },
            )
        }
    }

    fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun maybeNotify(ctx: Context, data: TransitData, store: UserStore, s: Suggestion?, now: LocalDateTime) {
        val j = s?.journey ?: return
        if (!s.confident || !canNotify(ctx)) return
        val nowMin = now.hour * 60 + now.minute
        val wait = j.leaveAt - nowMin
        if (wait !in 0..LEAD_MIN) return
        val key = "${now.toLocalDate()}|${j.legs.first().trip.id}|${j.boardingStopId}"
        if (!store.markNotified(key)) return

        ensureChannel(ctx)
        val stop = data.stops[j.boardingStopId]?.name ?: j.boardingStopId
        val line = data.lines[j.legs.first().trip.lineId]?.shortName ?: ""
        val title = if (wait <= 2) "Saia agora para ${s.destName}" else "Saia daqui a $wait min para ${s.destName}"
        val text = "Linha $line às ${formatTime(j.departure)} em $stop · chega às ${formatTime(j.arriveAt)}"
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n${s.reason}"))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(1, n)
        } catch (_: SecurityException) { }
    }
}
