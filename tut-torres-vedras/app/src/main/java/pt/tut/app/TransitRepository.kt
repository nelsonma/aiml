package pt.tut.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pt.tut.core.TransitData
import java.io.File

/** Carrega (e guarda em memória) os horários: ficheiro importado ou o que vem com a app. */
object TransitRepository {
    private val mutex = Mutex()
    @Volatile private var cached: TransitData? = null

    fun importedFile(ctx: Context) = File(ctx.applicationContext.filesDir, "tut_data.json")

    suspend fun get(ctx: Context): TransitData = mutex.withLock {
        cached ?: withContext(Dispatchers.IO) {
            val f = importedFile(ctx)
            val text = if (f.exists()) f.readText()
            else ctx.assets.open("tut_data.json").bufferedReader().use { it.readText() }
            TransitData.parse(text)
        }.also { cached = it }
    }

    /** Valida e guarda um ficheiro novo. */
    suspend fun import(ctx: Context, text: String): TransitData = mutex.withLock {
        val d = TransitData.parse(text)
        withContext(Dispatchers.IO) { importedFile(ctx).writeText(text) }
        cached = d
        d
    }

    suspend fun reset(ctx: Context) {
        mutex.withLock {
            withContext(Dispatchers.IO) { importedFile(ctx).delete() }
            cached = null
        }
    }
}
