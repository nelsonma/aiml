package pt.tut.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/** Conteúdo de version.json, publicado pelo GitHub Actions no ramo tut-apk. */
@Serializable
data class RemoteVersion(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String = "",
    val dataVersion: String = "",
    val dataUrl: String = "",
)

/**
 * Sistema de atualizações:
 *  - app nova: avisa e abre o link do APK (instala por cima, o progresso mantém-se);
 *  - horários novos: descarrega e aplica logo, sem precisar de nova app.
 */
object UpdateChecker {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetch(): RemoteVersion? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString(RemoteVersion.serializer(), download(BuildConfig.UPDATE_URL)) }.getOrNull()
    }

    fun isNewerApp(r: RemoteVersion) = r.versionCode > BuildConfig.VERSION_CODE

    /** Descarrega e importa os horários se forem de outra versão. Devolve true se atualizou. */
    suspend fun updateData(ctx: Context, r: RemoteVersion, currentVersion: String?): Boolean {
        if (r.dataUrl.isBlank() || r.dataVersion.isBlank() || r.dataVersion == currentVersion) return false
        return runCatching {
            val text = withContext(Dispatchers.IO) { download(r.dataUrl) }
            TransitRepository.import(ctx, text) // valida antes de guardar
            true
        }.getOrDefault(false)
    }

    private fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        c.setRequestProperty("Cache-Control", "no-cache")
        return try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
