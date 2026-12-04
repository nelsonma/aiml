package pt.tut.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import java.time.Duration
import java.time.LocalDateTime

/** Aviso único "está na hora de sair" para apanhar um autocarro escolhido no mapa. */
class ReminderWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val ctx = applicationContext
        if (!Notifier.canNotify(ctx)) return Result.success()
        Notifier.ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 2, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = inputData.getString(TEXT).orEmpty()
        val n = NotificationCompat.Builder(ctx, Notifier.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setContentTitle(inputData.getString(TITLE).orEmpty())
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(2, n) } catch (_: SecurityException) { }
        return Result.success()
    }

    companion object {
        private const val TITLE = "title"
        private const val TEXT = "text"
        private const val NAME = "tut-reminder"

        /** Agenda o aviso para [at] (substitui um aviso anterior). Devolve false se já passou. */
        fun schedule(ctx: Context, at: LocalDateTime, title: String, text: String): Boolean {
            val delay = Duration.between(LocalDateTime.now(), at)
            if (delay.isNegative) return false
            val req = OneTimeWorkRequestBuilder<ReminderWorker>()
                .setInitialDelay(delay)
                .setInputData(workDataOf(TITLE to title, TEXT to text))
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, req)
            return true
        }
    }
}
