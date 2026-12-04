package pt.tut.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Atualização da app por dentro da própria app (sem browser nem gestor de ficheiros):
 * descarrega o APK em segundo plano e instala-o com o PackageInstaller.
 *
 * - A 1.ª vez o Android pede autorização ("instalar apps desta origem") e confirmação.
 * - Depois de a app se ter atualizado a si própria uma vez, passa a ser a "instaladora" de si mesma
 *   e, no Android 12 ou mais recente, as atualizações seguintes instalam-se sem perguntar
 *   (feitas quando a app vai para segundo plano, para não interromper).
 */
object AppUpdater {
    sealed interface State {
        data object Idle : State
        data class Downloading(val versionName: String, val progress: Float) : State
        data class Ready(val versionName: String, val versionCode: Int) : State
        data class Installing(val versionName: String) : State
        data class Failed(val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Idle)
    private const val ACTION_STATUS = "pt.tut.app.UPDATE_STATUS"

    private fun apkFile(ctx: Context) = File(ctx.cacheDir, "update.apk")

    /** Pode atualizar sem perguntar? (Android 12+ e a app foi instalada/atualizada por ela própria.) */
    fun canUpdateSilently(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val installer = runCatching { ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName }.getOrNull()
        return installer == ctx.packageName
    }

    /** O utilizador já autorizou a app a instalar atualizações? */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    /** Abre as definições para autorizar "instalar apps desconhecidas" desta app. */
    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Descarrega o APK (se ainda não estiver descarregado). */
    suspend fun download(ctx: Context, r: RemoteVersion): Boolean = withContext(Dispatchers.IO) {
        val f = apkFile(ctx)
        val cur = state.value
        if (cur is State.Ready && cur.versionCode == r.versionCode && f.exists()) return@withContext true
        if (cur is State.Downloading) return@withContext false
        // já descarregada antes (ex.: instalação cancelada): não voltar a descarregar
        if (f.exists()) {
            @Suppress("DEPRECATION")
            val code = ctx.packageManager.getPackageArchiveInfo(f.path, 0)?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else it.versionCode }
            if (code == r.versionCode) { state.value = State.Ready(r.versionName, code); return@withContext true }
        }
        state.value = State.Downloading(r.versionName, 0f)
        runCatching {
            val tmp = File(ctx.cacheDir, "update.apk.part")
            val c = URL(r.apkUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("Cache-Control", "no-cache")
            try {
                if (c.responseCode != 200) error("HTTP ${c.responseCode}")
                val total = c.contentLengthLong.takeIf { it > 0 } ?: -1L
                c.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L; var lastPct = -1
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; state.value = State.Downloading(r.versionName, pct / 100f) }
                            }
                        }
                    }
                }
            } finally { c.disconnect() }
            // confirmar que é mesmo uma versão mais recente desta app
            val info = ctx.packageManager.getPackageArchiveInfo(tmp.path, 0)
                ?: error("Ficheiro de atualização inválido")
            if (info.packageName != ctx.packageName) error("Pacote errado")
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
            if (code <= BuildConfig.VERSION_CODE) error("A versão descarregada não é mais recente")
            f.delete(); tmp.renameTo(f)
            state.value = State.Ready(r.versionName, code)
            true
        }.getOrElse { e ->
            state.value = State.Failed("Falhou a transferência: ${e.message}")
            false
        }
    }

    /** Instala o APK descarregado. Se o Android precisar de confirmação, mostra o ecrã do sistema. */
    fun install(ctx: Context) {
        val ready = state.value as? State.Ready ?: return
        val f = apkFile(ctx)
        if (!f.exists()) { state.value = State.Idle; return }
        runCatching {
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(ctx.packageName)
                setSize(f.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                s.openWrite("tut.apk", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val status = PendingIntent.getBroadcast(ctx, id,
                    Intent(ctx, UpdateStatusReceiver::class.java).setAction(ACTION_STATUS), flags)
                state.value = State.Installing(ready.versionName)
                s.commit(status.intentSender)
            }
        }.onFailure { e -> state.value = State.Failed("Não foi possível instalar: ${e.message}") }
    }

    internal fun onStatus(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }
            PackageInstaller.STATUS_SUCCESS -> { apkFile(ctx).delete(); state.value = State.Idle }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "erro desconhecido"
                // cancelada pelo utilizador: fica pronta para tentar outra vez
                val ready = apkFile(ctx).exists()
                state.value = if (ready) State.Failed("Atualização não instalada ($msg). Tente outra vez.") else State.Failed(msg)
            }
        }
    }

    /** Depois de atualizada: notificação para voltar a abrir a app. */
    internal fun notifyUpdated(ctx: Context) {
        if (!Notifier.canNotify(ctx)) return
        Notifier.ensureChannel(ctx)
        val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, Notifier.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setContentTitle("Modo Rota atualizado para a versão ${BuildConfig.VERSION_NAME}")
            .setContentText("Toque para abrir.")
            .setContentIntent(open).setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(4, n) }
    }
}

class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = AppUpdater.onStatus(context, intent)
}

/** A app acabou de ser atualizada. */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            AppUpdater.notifyUpdated(context)
            SuggestionWorker.schedule(context)
        }
    }
}
