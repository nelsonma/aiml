package pt.tut.app

import android.content.Context
import androidx.work.*
import pt.tut.core.Suggester
import pt.tut.core.Suggestion
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Corre a cada 15 minutos (e logo depois de cada consulta): calcula a sugestão de percurso
 * a partir do histórico, atualiza o widget e, se for hora de sair, envia a notificação.
 * Não usa localização em segundo plano: a partida é a paragem que costuma usar.
 */
class SuggestionWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = UserStore.get(ctx)
        val data = runCatching { TransitRepository.get(ctx) }.getOrElse { return Result.success() }
            .withStopPositions(store.data.value.stopPositions)
        val now = LocalDateTime.now()
        val suggestion: Suggestion? = runCatching {
            Suggester(data).suggest(store.data.value, store.history.value, Suggester.Context(now, null, null), max = 1).firstOrNull()
        }.getOrNull()

        SuggestionWidget.updateAll(ctx, data, store, suggestion, now)
        if (store.notificationsEnabled.value) Notifier.maybeNotify(ctx, data, store, suggestion, now)
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "tut-suggestions"
        private const val ONCE = "tut-suggestions-now"

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<SuggestionWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun runNow(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                ONCE, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SuggestionWorker>().build(),
            )
        }
    }
}
