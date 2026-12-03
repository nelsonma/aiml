package pt.tut.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import pt.tut.core.UserData

/** Guarda favoritos, sítios e habituais em SharedPreferences (JSON). */
class UserStore(context: Context) {
    private val prefs = context.getSharedPreferences("tut_user", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _data = MutableStateFlow(load())
    val data: StateFlow<UserData> = _data.asStateFlow()

    private fun load(): UserData =
        prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString(UserData.serializer(), it) }.getOrNull() }
            ?: UserData()

    fun update(transform: (UserData) -> UserData) {
        val new = transform(_data.value)
        _data.value = new
        prefs.edit().putString(KEY, json.encodeToString(UserData.serializer(), new)).apply()
    }

    private companion object { const val KEY = "user_data" }
}
