package pt.tut.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import pt.tut.core.GameState
import pt.tut.core.DelayModel
import pt.tut.core.HistoryEntry
import pt.tut.core.OnlineSession
import pt.tut.core.PlannedReturn
import pt.tut.core.StopDelay
import pt.tut.core.Profile
import pt.tut.core.UserData

/**
 * Tudo o que é do utilizador, guardado só no telemóvel (SharedPreferences, JSON):
 * favoritos, sítios, habituais, histórico de consultas e definições.
 * Uma única instância por processo, partilhada pela app, widget e notificações.
 */
class UserStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("tut_user", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val historySerializer = ListSerializer(HistoryEntry.serializer())

    private val _data = MutableStateFlow(
        prefs.getString(KEY_USER, null)?.let { runCatching { json.decodeFromString(UserData.serializer(), it) }.getOrNull() } ?: UserData()
    )
    val data: StateFlow<UserData> = _data.asStateFlow()

    private val _history = MutableStateFlow(
        prefs.getString(KEY_HISTORY, null)?.let { runCatching { json.decodeFromString(historySerializer, it) }.getOrNull() } ?: emptyList()
    )
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private val _game = MutableStateFlow(
        prefs.getString(KEY_GAME, null)?.let { runCatching { json.decodeFromString(GameState.serializer(), it) }.getOrNull() } ?: GameState()
    )
    val game: StateFlow<GameState> = _game.asStateFlow()

    private val _profile = MutableStateFlow(
        prefs.getString(KEY_PROFILE, null)?.let { runCatching { json.decodeFromString(Profile.serializer(), it) }.getOrNull() } ?: Profile()
    )
    val profile: StateFlow<Profile> = _profile.asStateFlow()

    @Synchronized
    fun updateGame(transform: (GameState) -> GameState) {
        val new = transform(_game.value)
        _game.value = new
        prefs.edit().putString(KEY_GAME, json.encodeToString(GameState.serializer(), new)).apply()
    }

    fun setGame(state: GameState) = updateGame { state }

    fun setProfile(p: Profile) {
        _profile.value = p
        prefs.edit().putString(KEY_PROFILE, json.encodeToString(Profile.serializer(), p)).apply()
    }

    // ---- conta online (classificação e envio de medições) ----
    private val _online = MutableStateFlow(
        prefs.getString(KEY_ONLINE, null)?.let { runCatching { json.decodeFromString(OnlineSession.serializer(), it) }.getOrNull() } ?: OnlineSession()
    )
    val online: StateFlow<OnlineSession> = _online.asStateFlow()

    @Synchronized
    fun setOnline(s: OnlineSession) {
        _online.value = s
        prefs.edit().putString(KEY_ONLINE, json.encodeToString(OnlineSession.serializer(), s)).apply()
    }

    private val delaySerializer = ListSerializer(StopDelay.serializer())
    private val _delays = MutableStateFlow(DelayModel(
        prefs.getString(KEY_DELAYS, null)?.let { runCatching { json.decodeFromString(delaySerializer, it) }.getOrNull() } ?: emptyList()
    ))
    /** Atrasos habituais por paragem, aprendidos com as viagens de toda a gente. */
    val delays: StateFlow<DelayModel> = _delays.asStateFlow()
    /** Dia em que os atrasos habituais foram descarregados pela última vez. */
    val delaysDay: Long get() = prefs.getLong(KEY_DELAYS_DAY, 0)

    fun setDelays(list: List<StopDelay>, epochDay: Long) {
        _delays.value = DelayModel(list)
        prefs.edit().putString(KEY_DELAYS, json.encodeToString(delaySerializer, list)).putLong(KEY_DELAYS_DAY, epochDay).apply()
    }

    private val _plannedReturn = MutableStateFlow(
        prefs.getString(KEY_RETURN, null)?.let { runCatching { json.decodeFromString(PlannedReturn.serializer(), it) }.getOrNull() }
    )
    /** Volta guardada numa "ida e volta" (nulo = nenhuma). */
    val plannedReturn: StateFlow<PlannedReturn?> = _plannedReturn.asStateFlow()

    fun setPlannedReturn(p: PlannedReturn?) {
        _plannedReturn.value = p
        prefs.edit().apply { if (p == null) remove(KEY_RETURN) else putString(KEY_RETURN, json.encodeToString(PlannedReturn.serializer(), p)) }.apply()
    }

    private val _notifications = MutableStateFlow(prefs.getBoolean(KEY_NOTIF, true))
    val notificationsEnabled: StateFlow<Boolean> = _notifications.asStateFlow()

    private val _tracking = MutableStateFlow(prefs.getInt(KEY_TRACKING, 0))
    /** Seguimento GPS: 0 = desligado, 1 = tempo real, ou intervalo em segundos. */
    val trackingIntervalSec: StateFlow<Int> = _tracking.asStateFlow()

    fun setTrackingIntervalSec(s: Int) {
        _tracking.value = s
        prefs.edit().putInt(KEY_TRACKING, s).apply()
    }

    @Synchronized
    fun update(transform: (UserData) -> UserData) {
        val new = transform(_data.value)
        _data.value = new
        prefs.edit().putString(KEY_USER, json.encodeToString(UserData.serializer(), new)).apply()
    }

    @Synchronized
    fun addHistory(e: HistoryEntry) {
        val last = _history.value.lastOrNull()
        // Evita duplicados quando a mesma consulta é repetida no mesmo minuto
        if (last != null && last.epochDay == e.epochDay && last.minuteOfDay == e.minuteOfDay && last.destKey == e.destKey) return
        val new = (_history.value + e).takeLast(MAX_HISTORY)
        _history.value = new
        prefs.edit().putString(KEY_HISTORY, json.encodeToString(historySerializer, new)).apply()
    }

    fun clearHistory() {
        _history.value = emptyList()
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun setNotificationsEnabled(on: Boolean) {
        _notifications.value = on
        prefs.edit().putBoolean(KEY_NOTIF, on).apply()
    }

    /** Marca uma notificação como enviada; devolve false se já tinha sido enviada. */
    fun markNotified(key: String): Boolean {
        if (prefs.getString(KEY_LAST_NOTIF, null) == key) return false
        prefs.edit().putString(KEY_LAST_NOTIF, key).apply()
        return true
    }

    companion object {
        private const val KEY_USER = "user_data"
        private const val KEY_HISTORY = "history"
        private const val KEY_NOTIF = "notifications"
        private const val KEY_GAME = "game"
        private const val KEY_TRACKING = "tracking_interval"
        private const val KEY_PROFILE = "profile"
        private const val KEY_LAST_NOTIF = "last_notification"
        private const val KEY_ONLINE = "online_session"
        private const val KEY_DELAYS = "stop_delays"
        private const val KEY_DELAYS_DAY = "stop_delays_day"
        private const val KEY_RETURN = "planned_return"
        private const val MAX_HISTORY = 400

        @Volatile private var instance: UserStore? = null
        fun get(context: Context): UserStore =
            instance ?: synchronized(this) { instance ?: UserStore(context.applicationContext).also { instance = it } }
    }
}
