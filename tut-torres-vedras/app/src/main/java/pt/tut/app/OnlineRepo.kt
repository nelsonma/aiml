package pt.tut.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pt.tut.core.Backend
import pt.tut.core.BackendException
import pt.tut.core.GroupRow
import pt.tut.core.LeaderRow
import pt.tut.core.LiveReply
import pt.tut.core.OnlineSession
import pt.tut.core.Sync
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Parte online da app: conta anónima, classificação e envio das medições de viagem para a base de dados partilhada.
 * Só funciona depois de o utilizador escolher "Entrar na classificação"; até lá nada sai do telemóvel.
 */
object OnlineRepo {
    private val mutex = Mutex()
    private val backend by lazy { Backend(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY, BuildConfig.VERSION_NAME) }
    private fun nowSec() = System.currentTimeMillis() / 1000
    const val OFFLINE = "Sem ligação à internet."

    private fun message(e: Throwable): String = when {
        e is BackendException && e.anonymousDisabled -> "A classificação online ainda não está ativa. Tenta mais tarde."
        e is BackendException && e.inviteInvalid -> "Esse código de convite não é válido. Pede-o a quem te passou a app."
        e is BackendException -> "Não foi possível: ${e.message}"
        else -> OFFLINE
    }

    /** Sessão com token válido; se a conta já não existir no servidor, esquece-a (é preciso voltar a entrar). */
    private fun ensure(store: UserStore): OnlineSession? {
        val s = store.online.value
        if (!s.signedIn) return null
        return try {
            backend.fresh(s, nowSec()).also { if (it != s) store.setOnline(it) }
        } catch (e: BackendException) {
            if (e.status in 400..499) { store.setOnline(OnlineSession(nickname = s.nickname, groupCode = s.groupCode)); null } else throw e
        }
    }

    /** Envia o que está por enviar (pontos e medições). Devolve a mensagem de erro, ou nulo se correu bem. */
    suspend fun sync(ctx: Context): String? = withContext(NonCancellable) {
        mutex.withLock {
            val store = UserStore.get(ctx)
            if (!store.online.value.joined) return@withLock null
            val today = LocalDate.now()
            try {
                val s = withContext(Dispatchers.IO) { ensure(store) } ?: return@withLock "É preciso voltar a entrar na classificação."
                val g = store.game.value
                val out = withContext(Dispatchers.IO) { Sync.run(backend, s, g, today, nowSec()) }
                store.setOnline(out.session)
                if (out.changed) withContext(Dispatchers.Main) { store.updateGame(out::applyTo) }
                // uma vez por dia: atrasos habituais por paragem (para prever melhor)
                if (out.error == null && store.delaysDay != today.toEpochDay()) withContext(Dispatchers.IO) {
                    runCatching { backend.stopDelays(out.session) }.onSuccess { store.setDelays(it, today.toEpochDay()) }
                }
                out.error?.let { if (it == "Sem ligação") OFFLINE else it }
            } catch (e: Exception) { message(e) }
        }
    }

    /** Entrar (com o código de convite [invite]) ou mudar alcunha/turma. Devolve a mensagem de erro, ou nulo se correu bem. */
    suspend fun join(ctx: Context, nickname: String, group: String?, invite: String?): String? = withContext(NonCancellable) {
        mutex.withLock {
            val store = UserStore.get(ctx)
            try {
                val first = withContext(Dispatchers.IO) {
                    var s = ensure(store) ?: backend.signInAnonymous(nowSec())
                    val wasJoined = store.online.value.joined   // lido depois de ensure, que esquece uma conta já apagada
                    store.setOnline(s)                       // guarda já a conta, mesmo que o perfil falhe
                    s = backend.saveProfile(s, nickname, group, invite.takeIf { !wasJoined })
                    store.setOnline(s)
                    !wasJoined
                }
                // a classificação conta os pontos ganhos a partir de agora
                if (first) withContext(Dispatchers.Main) { store.updateGame { it.copy(xpSynced = it.xp) } }
                null
            } catch (e: Exception) { message(e) }
        }
    }

    class Board(val rows: List<LeaderRow> = emptyList(), val groups: List<GroupRow> = emptyList())

    /** [group]: código da turma, nulo para todos. [byGroup]: turma contra turma. */
    suspend fun board(ctx: Context, period: String, group: String?, byGroup: Boolean): Result<Board> = mutex.withLock {
        val store = UserStore.get(ctx)
        runCatching {
            withContext(Dispatchers.IO) {
                val s = ensure(store) ?: error("É preciso voltar a entrar na classificação.")
                if (byGroup) Board(groups = backend.groupLeaderboard(s, period)) else Board(rows = backend.leaderboard(s, period, group))
            }
        }.recoverCatching { throw Exception(if (it is IllegalStateException) it.message else message(it)) }
    }

    /**
     * Tempo real (experimental): previsões em direto que o servidor pede ao motor oficial da Barraqueiro.
     * Só para quem entrou na classificação. Envia apenas o número da linha e a paragem. Nulo se não der (sem rede, etc.).
     */
    suspend fun live(ctx: Context, line: String?, stopId: String?): LiveReply? {
        val store = UserStore.get(ctx)
        if (!store.online.value.joined) return null
        return try {
            val s = mutex.withLock { withContext(Dispatchers.IO) { ensure(store) } } ?: return null
            withContext(Dispatchers.IO) { backend.live(s, line, stopId) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
    }

    /** Apaga a conta online (perfil e pontos). As medições de viagem já enviadas ficam sem ligação à conta. */
    suspend fun leave(ctx: Context): String? = withContext(NonCancellable) {
        mutex.withLock {
            val store = UserStore.get(ctx)
            try {
                withContext(Dispatchers.IO) { ensure(store)?.let { backend.deleteMyData(it) } }
                store.setOnline(OnlineSession())
                null
            } catch (e: Exception) { message(e) }
        }
    }
}

/** Envio em segundo plano: espera por internet (ex.: Wi-Fi de casa) e tenta outra vez se falhar. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val err = OnlineRepo.sync(applicationContext)
        return if (err == OnlineRepo.OFFLINE && runAttemptCount < 6) Result.retry() else Result.success()
    }

    companion object {
        fun enqueue(ctx: Context) {
            if (!UserStore.get(ctx).online.value.joined) return
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("tut-sync", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}
