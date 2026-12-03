package pt.tut.app

import android.app.Application
import android.location.Location
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.tut.core.*
import java.io.File
import java.time.LocalDateTime
import java.util.UUID

class TutViewModel(app: Application) : AndroidViewModel(app) {
    private val store = UserStore(app)
    val user: StateFlow<UserData> = store.data

    private val _transit = MutableStateFlow<TransitData?>(null)
    val transit: StateFlow<TransitData?> = _transit.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val _location = MutableStateFlow<Location?>(null)
    val location: StateFlow<Location?> = _location.asStateFlow()

    private val _now = MutableStateFlow(LocalDateTime.now())
    /** Hora atual, atualizada a cada 30 s para refrescar os "daqui a X min". */
    val now: StateFlow<LocalDateTime> = _now.asStateFlow()

    private var planner: Planner? = null
    private var assistant: Assistant? = null

    private val importedFile get() = File(getApplication<Application>().filesDir, "tut_data.json")

    init {
        viewModelScope.launch { loadData() }
        viewModelScope.launch {
            while (true) { delay(30_000); _now.value = LocalDateTime.now() }
        }
    }

    private suspend fun loadData() {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val text = if (importedFile.exists()) importedFile.readText()
                else getApplication<Application>().assets.open("tut_data.json").bufferedReader().use { it.readText() }
                TransitData.parse(text)
            }
        }
        result.onSuccess { setData(it); _loadError.value = null }
            .onFailure { _loadError.value = "Erro a ler os horários: ${it.message}" }
    }

    private fun setData(d: TransitData) {
        planner = Planner(d)
        assistant = Assistant(d, planner!!)
        _transit.value = d
    }

    /** Importa um ficheiro tut_data.json (por exemplo com os horários oficiais atualizados). */
    fun importData(uri: Uri, onDone: (String) -> Unit) = viewModelScope.launch {
        val msg = withContext(Dispatchers.IO) {
            runCatching {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)!!
                    .bufferedReader().use { it.readText() }
                val d = TransitData.parse(text) // valida antes de guardar
                importedFile.writeText(text)
                d
            }
        }
        msg.onSuccess { setData(it); onDone("Horários importados: ${it.stops.size} paragens, ${it.lines.size} linhas.") }
            .onFailure { onDone("Ficheiro inválido: ${it.message}") }
    }

    fun resetData() = viewModelScope.launch {
        withContext(Dispatchers.IO) { importedFile.delete() }
        loadData()
    }

    fun refreshLocation() {
        _now.value = LocalDateTime.now()
        LocationHelper.requestCurrent(getApplication()) { _location.value = it }
    }

    // ---- tempo ----
    fun dayType(): DayType = ServiceCalendar.dayType(_now.value.toLocalDate())
    fun minutesNow(): Int = _now.value.hour * 60 + _now.value.minute

    // ---- consultas ----
    fun nextDepartures(stopId: String, limit: Int = 3): List<Departure> =
        planner?.nextDepartures(stopId, dayType(), minutesNow(), limit).orEmpty()

    fun ask(question: String): Answer? {
        val a = assistant ?: return null
        _now.value = LocalDateTime.now()
        val loc = _location.value
        return a.answer(question, user.value, loc?.latitude, loc?.longitude, dayType(), minutesNow())
    }

    fun runRoutine(r: Routine): Answer? {
        val a = assistant ?: return null
        _now.value = LocalDateTime.now()
        val loc = _location.value
        return a.runRoutine(r, user.value, loc?.latitude, loc?.longitude, dayType(), minutesNow())
    }

    /** Planeamento a partir do formulário (sem texto livre). originStopId nulo = localização atual. */
    fun planManual(originStopId: String?, destination: PlaceRef, intent: Intent, time: Int?): Answer? {
        val a = assistant ?: return null
        val p = planner ?: return null
        _now.value = LocalDateTime.now()
        val origins = originStopId?.let { listOf(StopAccess(it, 0)) }
            ?: _location.value?.let { p.accessFromPoint(it.latitude, it.longitude) }
            ?: return Answer("Ative a localização ou escolha a paragem de partida.", emptyList(), null)
        return a.plan(intent, time, origins, a.accessFor(destination), a.destName(destination), dayType(), minutesNow(), null)
    }

    // ---- dados do utilizador ----
    fun toggleFavorite(stopId: String) = store.update { u ->
        u.copy(favoriteStopIds = if (stopId in u.favoriteStopIds) u.favoriteStopIds - stopId else u.favoriteStopIds + stopId)
    }

    fun savePlace(place: SavedPlace) = store.update { u ->
        u.copy(places = u.places.filterNot { it.id == place.id } + place)
    }

    fun deletePlace(id: String) = store.update { u ->
        u.copy(places = u.places.filterNot { it.id == id }, routines = u.routines.filterNot { it.destinationPlaceId == id })
    }

    fun saveRoutine(r: Routine) = store.update { u ->
        u.copy(routines = u.routines.filterNot { it.id == r.id } + r)
    }

    fun deleteRoutine(id: String) = store.update { u -> u.copy(routines = u.routines.filterNot { it.id == id }) }

    fun newId(): String = UUID.randomUUID().toString()
}
