package pt.tut.app

import android.app.Application
import android.location.Location
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pt.tut.core.*
import java.time.LocalDateTime
import java.util.UUID

@OptIn(kotlinx.coroutines.FlowPreview::class)
class TutViewModel(app: Application) : AndroidViewModel(app) {
    private val store = UserStore.get(app)
    val user: StateFlow<UserData> = store.data
    val history: StateFlow<List<HistoryEntry>> = store.history
    val notificationsEnabled: StateFlow<Boolean> = store.notificationsEnabled
    val game: StateFlow<GameState> = store.game
    val profile: StateFlow<Profile> = store.profile

    private val _outcome = MutableStateFlow<MissionOutcome?>(null)
    /** Resultado da última missão concluída (para o ecrã "Missão cumprida"). */
    val outcome: StateFlow<MissionOutcome?> = _outcome.asStateFlow()

    private val _update = MutableStateFlow<RemoteVersion?>(null)
    /** Versão nova da app disponível (para mostrar o aviso). */
    val update: StateFlow<RemoteVersion?> = _update.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _transit = MutableStateFlow<TransitData?>(null)
    val transit: StateFlow<TransitData?> = _transit.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val _location = LocationBus.location
    val location: StateFlow<Location?> = _location.asStateFlow()
    val trackingIntervalSec: StateFlow<Int> = store.trackingIntervalSec
    val trackingActive: StateFlow<Boolean> = LocationBus.trackingActive.asStateFlow()

    private val _mapJourney = MutableStateFlow<Journey?>(null)
    /** Viagem a desenhar no mapa. */
    val mapJourney: StateFlow<Journey?> = _mapJourney.asStateFlow()
    private val _mapMode = MutableStateFlow(false)
    /** Ecrã "Perto" em modo mapa. */
    val mapMode: StateFlow<Boolean> = _mapMode.asStateFlow()

    private var foregroundListener: android.location.LocationListener? = null

    private val _now = MutableStateFlow(LocalDateTime.now())
    /** Hora atual, atualizada a cada 30 s para refrescar os "daqui a X min". */
    val now: StateFlow<LocalDateTime> = _now.asStateFlow()

    private val _suggestions = MutableStateFlow<List<Suggestion>>(emptyList())
    /** Percursos sugeridos automaticamente (histórico + localização + hora). */
    val suggestions: StateFlow<List<Suggestion>> = _suggestions.asStateFlow()

    private var baseData: TransitData? = null
    private var planner: Planner? = null
    /** Rede pedonal (ruas do OpenStreetMap) para medir e desenhar os percursos a pé. */
    private var walkGraph: WalkGraph? = null

    /** Percurso a pé pelas ruas entre dois pontos (nulo = fora da rede; desenha-se em linha reta). */
    fun walkRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): WalkRoute? =
        walkGraph?.route(fromLat, fromLon, toLat, toLon)
    private var assistant: Assistant? = null
    private var suggester: Suggester? = null

    // Estado usado pelas corrotinas lançadas no init: tem de ser declarado ANTES dele. As corrotinas do viewModelScope
    // começam a correr logo dentro do init, e um campo declarado mais abaixo ainda estaria a nulo (a 2.10 não abria por isso).
    private var inForeground = false
    // ---- tempo real (experimental, só para quem está na classificação) ----
    private val _live = MutableStateFlow(LiveDelays.EMPTY)
    /** Atrasos vistos em direto, por volta do autocarro (vale até ao fim dessa volta). */
    val live: StateFlow<LiveDelays> = _live.asStateFlow()
    private var liveObs: List<LiveObs> = emptyList()
    private val liveKick = Channel<Unit>(Channel.CONFLATED)
    /** Opção que o utilizador está a ver no mapa: (número da linha, paragem de entrada). */
    private var liveWatch: Pair<String, String>? = null
    /** O servidor disse que o tempo real está desligado: não insistir até esta hora (ms). */
    private var liveOffUntil = 0L

    init {
        viewModelScope.launch { loadData(); checkUpdates(silent = true) }
        SyncWorker.enqueue(app)
        // Missões concluídas automaticamente pelo seguimento GPS
        viewModelScope.launch {
            LocationBus.outcome.collect { o -> if (o != null) { _outcome.value = o; LocationBus.outcome.value = null } }
        }
        viewModelScope.launch {
            while (true) { delay(30_000); _now.value = LocalDateTime.now() }
        }
        // Tempo real: pergunta ao servidor de tempos a tempos (mais vezes quando há um autocarro à espera)
        viewModelScope.launch {
            while (true) {
                // o tempo real é um extra: um erro aqui nunca pode deitar a app abaixo
                val wait = try { pollLive() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { 60_000L }
                withTimeoutOrNull(wait) { liveKick.receive(); delay(1_000) }
            }
        }
        // Reaplica as posições de paragens corrigidas pelo utilizador
        viewModelScope.launch {
            store.data.map { it.stopPositions }.distinctUntilChanged().collect { baseData?.let(::setData) }
        }
        // Recalcula as sugestões quando muda a localização, a hora, os dados ou o histórico
        viewModelScope.launch {
            combine(_transit, _location, _now, store.data, store.history) { d, loc, now, u, h -> Inputs(d, loc, now, u, h) }
                .debounce(300)
                .collect { computeSuggestions(it) }
        }
    }

    private data class Inputs(val d: TransitData?, val loc: Location?, val now: LocalDateTime, val u: UserData, val h: List<HistoryEntry>)

    private suspend fun computeSuggestions(i: Inputs) {
        val s = suggester ?: return
        val result = withContext(Dispatchers.Default) {
            runCatching { s.suggest(i.u, i.h, Suggester.Context(i.now, i.loc?.latitude, i.loc?.longitude)) }.getOrDefault(emptyList())
        }
        _suggestions.value = result
    }

    private suspend fun loadData() {
        if (walkGraph == null) walkGraph = withContext(Dispatchers.IO) {
            runCatching { WalkGraph.fromBytes(getApplication<Application>().assets.open("walk_graph.bin").use { it.readBytes() }) }.getOrNull()
        }
        runCatching { TransitRepository.get(getApplication()) }
            .onSuccess { setData(it); _loadError.value = null }
            .onFailure { _loadError.value = "Erro a ler os horários: ${it.message}" }
    }

    private fun setData(base: TransitData) {
        baseData = base
        val d = base.withStopPositions(store.data.value.stopPositions)
        val p = Planner(d, walk = walkGraph)
        planner = p
        assistant = Assistant(d, p)
        suggester = Suggester(d, p)
        _transit.value = d
        liveKick.trySend(Unit)
    }

    /** Importa um ficheiro tut_data.json (por exemplo com os horários oficiais atualizados). */
    fun importData(uri: Uri, onDone: (String) -> Unit) = viewModelScope.launch {
        runCatching {
            val text = withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            }
            TransitRepository.import(getApplication(), text)
        }.onSuccess { setData(it); onDone("Horários importados: ${it.stops.size} paragens, ${it.lines.size} linhas.") }
            .onFailure { onDone("Ficheiro inválido: ${it.message}") }
    }

    fun resetData() = viewModelScope.launch {
        TransitRepository.reset(getApplication())
        loadData()
    }

    /** Procura app e horários novos. */
    fun checkUpdates(silent: Boolean = false) = viewModelScope.launch {
        val r = UpdateChecker.fetch()
        if (r == null) { if (!silent) _toast.value = "Não foi possível procurar atualizações (sem internet?)."; return@launch }
        if (UpdateChecker.updateData(getApplication(), r, _transit.value?.version)) {
            loadData()
            _toast.value = "Horários atualizados (${r.dataVersion.take(40)})."
        }
        if (UpdateChecker.isNewerApp(r)) {
            _update.value = r
            // descarrega logo em segundo plano; instala quando o utilizador quiser ou ao sair da app
            AppUpdater.download(getApplication(), r)
            if (!silent && AppUpdater.state.value is AppUpdater.State.Ready) installUpdate()
        } else if (!silent) _toast.value = "Tem a versão mais recente (${BuildConfig.VERSION_NAME})."
    }

    fun dismissUpdate() { _update.value = null }

    val appUpdate = AppUpdater.state

    /** Instalar a atualização já descarregada (pede autorização na 1.ª vez). */
    fun installUpdate() {
        val ctx = getApplication<Application>()
        if (!AppUpdater.canInstall(ctx)) {
            _toast.value = "Autorize a app a instalar atualizações e volte atrás."
            AppUpdater.openInstallPermission(ctx); return
        }
        when (AppUpdater.state.value) {
            is AppUpdater.State.Ready -> AppUpdater.install(ctx)
            is AppUpdater.State.Failed, AppUpdater.State.Idle -> _update.value?.let { r ->
                viewModelScope.launch { if (AppUpdater.download(ctx, r)) AppUpdater.install(ctx) }
            }
            else -> {}
        }
    }

    /** A app foi para segundo plano: se puder atualizar sem perguntar, instala agora (sem interromper). */
    fun onBackground() {
        val ctx = getApplication<Application>()
        if (AppUpdater.state.value is AppUpdater.State.Ready && AppUpdater.canUpdateSilently(ctx) && AppUpdater.canInstall(ctx) &&
            store.game.value.active == null) AppUpdater.install(ctx)
    }

    fun refreshLocation() {
        _now.value = LocalDateTime.now()
        LocationHelper.requestCurrent(getApplication()) { LocationBus.offer(it) }
    }

    // ---- seguimento GPS ----

    /** Chamado pela Activity em onResume/onPause. */
    fun onForeground(visible: Boolean) {
        inForeground = visible
        restartForegroundUpdates()
        if (visible) liveKick.trySend(Unit)
    }

    private fun restartForegroundUpdates() {
        LocationHelper.stopUpdates(getApplication(), foregroundListener)
        foregroundListener = null
        val sec = store.trackingIntervalSec.value
        if (inForeground && sec > 0) {
            foregroundListener = LocationHelper.startUpdates(getApplication(), TrackingService.intervalMs(sec)) { LocationBus.offer(it) }
        }
    }

    fun setTrackingIntervalSec(sec: Int) {
        store.setTrackingIntervalSec(sec)
        restartForegroundUpdates()
        if (store.game.value.active != null) {
            TrackingService.start(getApplication(), TrackingService.missionIntervalSec(sec))
        }
    }

    override fun onCleared() {
        LocationHelper.stopUpdates(getApplication(), foregroundListener)
        super.onCleared()
    }

    // ---- mapa ----
    fun setMapMode(on: Boolean) { _mapMode.value = on }
    fun showOnMap(j: Journey?) { _mapJourney.value = j; _mapWalk.value = null; if (j != null) _mapMode.value = true }

    /** Percurso a pé até uma paragem (para apanhar um autocarro), desenhado no mapa. */
    private val _mapWalk = MutableStateFlow<CatchPlan?>(null)
    val mapWalk: StateFlow<CatchPlan?> = _mapWalk.asStateFlow()
    fun showWalkOnMap(p: CatchPlan?) { _mapWalk.value = p; if (p != null) { _mapJourney.value = null; _mapMode.value = true } }

    /** Como chegar a [stopId] a tempo do autocarro das [busTime]; nulo sem localização. */
    fun catchPlan(stopId: String, busTime: Int): CatchPlan? {
        val d = _transit.value ?: return null
        val p = planner ?: return null
        val l = _location.value ?: return null
        _now.value = LocalDateTime.now()
        return CatchPlanner.plan(d, p, l.latitude, l.longitude, stopId, busTime, minutesNow(), dayType())
    }

    /** Pedido para abrir o mapa com um destino (ex.: "Casa" nos favoritos). */
    private val _mapTargetRequest = MutableStateFlow<SavedPlace?>(null)
    val mapTargetRequest: StateFlow<SavedPlace?> = _mapTargetRequest.asStateFlow()
    fun requestMapTarget(p: SavedPlace) { _mapJourney.value = null; _mapTargetRequest.value = p }
    fun consumeMapTarget() { _mapTargetRequest.value = null }

    /**
     * Opções para ir da minha posição até uma paragem ou ponto do mapa. [dayOffset] 0 = hoje, 1 = amanhã.
     * [departAt]: só sair a partir desta hora ("Sair às…"); nulo = sair agora.
     */
    fun planTrip(toLat: Double, toLon: Double, toStopId: String?, arriveBy: Int?, dayOffset: Int, departAt: Int? = null): TripResult? {
        val d = _transit.value ?: return null
        val p = planner ?: return null
        val l = _location.value ?: return null
        _now.value = LocalDateTime.now()
        val date = _now.value.toLocalDate().plusDays(dayOffset.toLong())
        val nowMin = if (dayOffset == 0) minutesNow() else 0
        val notBefore = maxOf(nowMin, departAt ?: 0)
        return MapTrip.plan(d, p, l.latitude, l.longitude, toLat, toLon, toStopId,
            arriveBy, ServiceCalendar.dayType(date), notBefore, planned = dayOffset != 0 || notBefore > nowMin)
    }

    // ---- ida e volta ----
    /** Volta guardada (ida e volta): aparece no mapa no dia, para ver as opções de regresso. */
    val plannedReturn: StateFlow<PlannedReturn?> = store.plannedReturn

    /** Opções para a volta: do destino ([fromLat], [fromLon]) para onde estou agora, a sair a partir das [departAt]. */
    fun planReturn(fromLat: Double, fromLon: Double, departAt: Int, dayOffset: Int): TripResult? {
        val d = _transit.value ?: return null
        val p = planner ?: return null
        val l = _location.value ?: return null
        val date = _now.value.toLocalDate().plusDays(dayOffset.toLong())
        return MapTrip.plan(d, p, fromLat, fromLon, l.latitude, l.longitude, null, null, ServiceCalendar.dayType(date), departAt, planned = true)
    }

    /** Guarda a volta: regressar de [destName] ao sítio onde estou agora, a sair a partir das [departAt]. */
    fun savePlannedReturn(destName: String, departAt: Int, dayOffset: Int) {
        val l = _location.value ?: return
        store.setPlannedReturn(PlannedReturn(_now.value.toLocalDate().toEpochDay() + dayOffset, departAt, destName, l.latitude, l.longitude))
    }

    fun clearPlannedReturn() = store.setPlannedReturn(null)

    /** Autocarros em circulação agora, na posição prevista pelo horário, e os que estão parados à espera da próxima partida. */
    fun predictedBuses(): List<BusPosition> {
        val d = _transit.value ?: return emptyList()
        val n = LocalDateTime.now()
        val day = ServiceCalendar.dayType(n.toLocalDate())
        val sec = n.toLocalTime().toSecondOfDay()
        return BusPositions.predict(d, day, sec, _live.value, System.currentTimeMillis() / 1000) +
            BusPositions.waiting(d, day, sec, _live.value)
    }

    // ---- tempo real (experimental, só para quem está na classificação): o estado está declarado antes do init ----

    /** A opção que está a ser vista no mapa (nulo = nenhuma): se o autocarro estiver para passar, pergunta-se por ele. */
    fun watchLive(j: Journey?) {
        val d = _transit.value
        val w = j?.takeIf { it.departure - minutesNow() in -LIVE_AFTER_MIN..LIVE_BEFORE_MIN }
            ?.let { d?.lines?.get(it.legs.first().trip.lineId)?.shortName?.let { n -> n to it.boardingStopId } }
        if (w != liveWatch) { liveWatch = w; if (w != null) liveKick.trySend(Unit) }
    }

    /** Paragem e linha por que vale a pena perguntar agora: a da missão (antes de entrar), senão a da opção que está à vista. */
    private fun liveTarget(): Pair<String, String>? {
        val d = _transit.value ?: return null
        val n = LocalDateTime.now(); val nowMin = n.hour * 60 + n.minute
        val m = store.game.value.active?.takeIf { !Game.isExpired(it, n.toLocalDate(), nowMin) } ?: return liveWatch
        if (m.boardedAt != null || m.departure - nowMin !in -LIVE_AFTER_MIN..LIVE_BEFORE_MIN) return null
        return d.lines[m.firstLineId]?.shortName?.let { it to m.boardingStopId }
    }

    /** Pede ao servidor (que é quem pergunta à Barraqueiro) e atualiza os atrasos. Devolve quanto esperar até à próxima (ms). */
    private suspend fun pollLive(): Long {
        val target = liveTarget()
        val nowMs = System.currentTimeMillis()
        if (inForeground && store.online.value.joined && _transit.value != null && nowMs >= liveOffUntil) {
            OnlineRepo.live(getApplication(), target?.first, target?.second)?.let { r ->
                if (!r.enabled) liveOffUntil = nowMs + 10 * 60_000
                liveObs = r.observations
            }
        }
        _transit.value?.let { d ->
            _live.value = RealTime.delays(d, ServiceCalendar.dayType(java.time.LocalDate.now()), liveObs, System.currentTimeMillis() / 1000)
        }
        return if (target != null) 20_000 else 60_000
    }

    /** Aviso 2 min antes de sair para uma opção planeada no mapa. */
    fun remindTrip(o: TripOption, destName: String, dayOffset: Int) {
        val d = _transit.value
        val at = _now.value.toLocalDate().plusDays(dayOffset.toLong()).atStartOfDay().plusMinutes((o.leaveAt - 2).toLong())
        val j = o.journey
        val text = if (j == null) "A pé: ${o.walkOnlyMin} min até $destName, chega às ${formatTime(o.arriveAt)}."
            else "Linha ${d?.lines?.get(j.legs.first().trip.lineId)?.shortName} às ${formatTime(j.departure)} em " +
                "${d?.stops?.get(j.boardingStopId)?.name} · chega às ${formatTime(o.arriveAt)}."
        _toast.value = if (ReminderWorker.schedule(getApplication(), at, "Saia agora para $destName", text))
            "Aviso marcado para as ${formatTime(o.leaveAt - 2)}" + (if (dayOffset == 1) " de amanhã." else ".")
        else "Já está na hora de sair!"
    }

    /** Avisa 2 min antes da hora de sair. */
    fun remindToLeave(plan: CatchPlan) {
        val leave = plan.leaveBy ?: return
        val stop = _transit.value?.stops?.get(plan.stopId)?.name ?: plan.stopId
        val today = _now.value.toLocalDate().atStartOfDay()
        val at = today.plusMinutes((leave - 2).toLong())
        val title = "Saia agora para $stop"
        val text = plan.summary
        _toast.value = if (ReminderWorker.schedule(getApplication(), at, title, text))
            "Aviso marcado para as ${formatTime(leave - 2)}."
        else "Já está na hora de sair!"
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
        val ans = a.answer(question, user.value, loc?.latitude, loc?.longitude, dayType(), minutesNow())
        val q = ans.question
        val dest = q?.destination
        if (q != null && dest != null && ans.journeys.isNotEmpty()) {
            record(originStopFor(q.origin), dest, q.intent.toMode(), q.time, ans)
        }
        return ans
    }

    fun runRoutine(r: Routine): Answer? {
        val a = assistant ?: return null
        _now.value = LocalDateTime.now()
        val loc = _location.value
        val ans = a.runRoutine(r, user.value, loc?.latitude, loc?.longitude, dayType(), minutesNow())
        val dest = r.destinationPlaceId?.let { id -> user.value.places.find { it.id == id } }?.let { PlaceRef.Place(it) }
            ?: r.destinationStopId?.let { _transit.value?.stops?.get(it) }?.let { PlaceRef.StopRef(it) }
        if (dest != null && ans.journeys.isNotEmpty()) record(r.originStopId, dest, r.mode, r.time, ans)
        return ans
    }

    /** Planeamento a partir do formulário (sem texto livre). originStopId nulo = localização atual. */
    fun planManual(originStopId: String?, destination: PlaceRef, intent: Intent, time: Int?): Answer? {
        val a = assistant ?: return null
        val p = planner ?: return null
        _now.value = LocalDateTime.now()
        val origins = originStopId?.let { listOf(StopAccess(it, 0)) }
            ?: _location.value?.let { p.accessFromPoint(it.latitude, it.longitude) }
            ?: return Answer("Ative a localização ou escolha a paragem de partida.", emptyList(), null)
        val ans = a.plan(intent, time, origins, a.accessFor(destination), a.destName(destination), dayType(), minutesNow(), null)
        if (ans.journeys.isNotEmpty()) record(originStopId, destination, intent.toMode(), time, ans)
        return ans
    }

    /** O utilizador tocou numa sugestão: reforça o histórico. */
    fun acceptSuggestion(s: Suggestion) {
        record(s.journey?.boardingStopId, s.destRef, s.mode, s.targetTime, s.answer)
    }

    private fun record(originStopId: String?, dest: PlaceRef, mode: RoutineMode, time: Int?, ans: Answer) {
        val loc = _location.value
        val origin = originStopId ?: ans.journeys.firstOrNull()?.boardingStopId
        store.addHistory(Suggester.entry(LocalDateTime.now(), origin, loc?.latitude, loc?.longitude, dest, mode, time))
        SuggestionWorker.runNow(getApplication()) // atualiza o widget
    }

    private fun originStopFor(ref: PlaceRef?): String? = when (ref) {
        is PlaceRef.Place -> ref.place.stopId
        is PlaceRef.StopRef -> ref.stop.id
        null -> null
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

    fun showToast(msg: String) { _toast.value = msg }
    fun saveRoutine(r: Routine) = store.update { u -> u.copy(routines = u.routines.filterNot { it.id == r.id } + r) }
    fun deleteRoutine(id: String) = store.update { u -> u.copy(routines = u.routines.filterNot { it.id == id }) }
    fun clearHistory() = store.clearHistory()

    /** "Estou nesta paragem": guarda a posição atual como a posição real da paragem. */
    fun setStopPositionHere(stopId: String): Boolean {
        val l = _location.value ?: return false
        store.update { u -> u.copy(stopPositions = u.stopPositions + (stopId to StopPosition(l.latitude, l.longitude))) }
        return true
    }
    fun setNotificationsEnabled(on: Boolean) = store.setNotificationsEnabled(on)

    // ---- jogo ----
    fun saveProfile(p: Profile) = store.setProfile(p.copy(onboarded = true))

    fun startMission(j: Journey, destName: String, deadline: Int?) {
        store.updateGame { Game.startMission(it, j, destName, deadline, _now.value.toLocalDate()) }
        _mapJourney.value = j
        TrackingService.start(getApplication(), TrackingService.missionIntervalSec(store.trackingIntervalSec.value))
        _toast.value = "Missão iniciada: ${destName}. O GPS deteta sozinho quando entra e sai do autocarro."
        liveKick.trySend(Unit)   // vê logo se o autocarro vem atrasado
    }

    fun cancelMission() {
        store.updateGame { Game.cancelMission(it) }
        TrackingService.stop(getApplication())
    }

    fun checkIn() {
        refreshLocation()
        val d = _transit.value ?: return
        val loc = _location.value
        _toast.value = when (val r = Game.checkIn(store.game.value, d, minutesNow(), loc?.latitude, loc?.longitude)) {
            is CheckResult.Ok -> { store.setGame(r.state); r.message }
            is CheckResult.TooFar -> if (r.meters < 0) "Sem localização. Ative o GPS e tente outra vez." else "Ainda está a ${r.meters} m da paragem."
            is CheckResult.Late -> r.message
            CheckResult.NoMission -> "Não há missão ativa."
        }
    }


    private fun reportResult(r: CheckResult): String = when (r) {
        is CheckResult.Ok -> { store.setGame(r.state); r.message }
        is CheckResult.TooFar -> if (r.meters < 0) "Sem localização. Ative o GPS e tente outra vez." else "O GPS diz que está a ${r.meters} m da paragem."
        is CheckResult.Late -> r.message
        CheckResult.NoMission -> "Não há missão ativa."
    }


    /** "O autocarro não passou". */
    fun reportNoShow() {
        refreshLocation()
        val d = _transit.value ?: return
        val l = _location.value
        val liveDelay = store.game.value.active?.let { _live.value[it.firstTripId]?.delayMin } ?: 0
        _toast.value = reportResult(Game.noShow(store.game.value, d, minutesNow(), l?.latitude, l?.longitude,
            l?.accuracy?.toInt(), System.currentTimeMillis() / 1000, liveDelay))
        if (store.game.value.active == null) { TrackingService.stop(getApplication()); SyncWorker.enqueue(getApplication()) }
    }


    /** "Como vai o autocarro?" (1 quase vazio … 4 cheio). */
    fun reportOccupancy(level: Int) { _toast.value = reportResult(Game.reportOccupancy(store.game.value, level)) }

    // ---- online: classificação e medições partilhadas ----
    val online: StateFlow<OnlineSession> = store.online
    /** Atrasos habituais por paragem (medidos por quem usa a app). */
    val delays: StateFlow<DelayModel> = store.delays

    enum class BoardScope { ALL, GROUP, GROUPS }
    data class BoardState(
        val period: String = "week", val scope: BoardScope = BoardScope.ALL,
        val rows: List<LeaderRow> = emptyList(), val groups: List<GroupRow> = emptyList(),
        val loading: Boolean = false, val error: String? = null,
    )
    private val _board = MutableStateFlow(BoardState())
    val board: StateFlow<BoardState> = _board.asStateFlow()

    /** Envia os meus pontos e medições e carrega a classificação. */
    fun loadBoard(period: String = _board.value.period, scope: BoardScope = _board.value.scope) = viewModelScope.launch {
        val app = getApplication<Application>()
        _board.value = _board.value.copy(period = period, scope = scope, loading = true, error = null)
        OnlineRepo.sync(app)
        val group = if (scope == BoardScope.GROUP) store.online.value.groupCode else null
        val r = OnlineRepo.board(app, period, group, byGroup = scope == BoardScope.GROUPS)
        val cur = _board.value
        if (cur.period != period || cur.scope != scope) return@launch      // entretanto escolheu outra
        _board.value = r.fold(
            { cur.copy(rows = it.rows, groups = it.groups, loading = false) },
            { cur.copy(loading = false, error = it.message ?: OnlineRepo.OFFLINE) })
    }

    /** Entrar na classificação (pede o código de convite) / mudar alcunha e turma. [onDone] recebe a mensagem de erro, ou nulo. */
    fun joinOnline(nickname: String, group: String, invite: String, onDone: (String?) -> Unit) {
        val nick = Online.cleanNickname(nickname) ?: return onDone("A alcunha tem de ter entre 2 e 20 letras.")
        val g = Online.cleanGroup(group).getOrElse { return onDone(it.message) }
        val code = if (online.value.joined) null
            else Online.cleanInvite(invite) ?: return onDone("Escreve o código de convite que te deram com a app.")
        viewModelScope.launch {
            val err = OnlineRepo.join(getApplication(), nick, g, code)
            onDone(err)
            if (err == null) loadBoard()
        }
    }

    fun leaveOnline() = viewModelScope.launch {
        _toast.value = OnlineRepo.leave(getApplication()) ?: "Conta online apagada. Os teus pontos continuam no telemóvel."
        _board.value = BoardState()
    }

    /** "costuma +3 min": atraso habitual medido nesta paragem a esta hora (vazio se não houver medições que cheguem). */
    fun usualDelayText(lineId: String, stopId: String, scheduled: Int): String {
        val d = store.delays.value.usualDelayMin(lineId, stopId, _now.value.toLocalDate(), scheduled) ?: return ""
        return when {
            d >= 2 -> "costuma +$d min"
            d <= -2 -> "costuma passar ${-d} min antes"
            else -> "costuma vir a horas"
        }
    }

    /** Partilhar os registos de horário em CSV (para professores / Câmara). */
    fun shareReports(ctx: android.content.Context) {
        val csv = DelayStats.toCsv(store.game.value.reports, _transit.value)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "Registos de horário TUT")
            putExtra(android.content.Intent.EXTRA_TEXT, csv)
        }
        ctx.startActivity(android.content.Intent.createChooser(send, "Partilhar registos"))
    }

    fun dismissOutcome() { _outcome.value = null }
    fun consumeToast() { _toast.value = null }

    /** Mostrar a surpresa de aniversário (uma vez por ano). */
    fun shouldShowBirthday(): Boolean {
        val p = store.profile.value
        val today = _now.value.toLocalDate()
        return p.isBirthday(today) && store.game.value.birthdayShownYear != today.year
    }

    fun birthdayShown() = store.updateGame { it.copy(birthdayShownYear = _now.value.year) }

    fun newId(): String = UUID.randomUUID().toString()
}

/** Pergunta-se pelo autocarro em direto desde estes minutos antes da hora até estes minutos depois. */
private const val LIVE_BEFORE_MIN = 30
private const val LIVE_AFTER_MIN = 45

fun Intent.toMode(): RoutineMode = when (this) {
    Intent.NEXT -> RoutineMode.NEXT
    Intent.ARRIVE_BY -> RoutineMode.ARRIVE_BY
    Intent.DEPART_AT -> RoutineMode.DEPART_AT
}
