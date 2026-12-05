package pt.tut.app.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import pt.tut.app.LocationHelper
import pt.tut.app.TutViewModel
import pt.tut.core.*
import kotlin.math.hypot

/** Centro de Torres Vedras. */
private val CENTER = GeoPoint(39.0915, -9.2600)

/** Imagens de satélite (Esri World Imagery): URL z/y/x. */
private class EsriSource(name: String, path: String, ext: String, maxZoom: Int) : OnlineTileSourceBase(
    name, 1, maxZoom, 256, ext,
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/$path/MapServer/tile/"),
    "Imagens © Esri, Maxar, Earthstar Geographics",
) {
    override fun getTileURLString(idx: Long): String =
        baseUrl + "${MapTileIndex.getZoom(idx)}/${MapTileIndex.getY(idx)}/${MapTileIndex.getX(idx)}"
}

private val SATELLITE = EsriSource("EsriWorldImagery", "World_Imagery", ".jpg", 19)
private val ROAD_LABELS = EsriSource("EsriTransportation", "Reference/World_Transportation", ".png", 19)
private val PLACE_LABELS = EsriSource("EsriPlaces", "Reference/World_Boundaries_and_Places", ".png", 19)

/** Destino tocado no mapa: uma paragem ou um ponto qualquer. */
private data class MapTarget(val lat: Double, val lon: Double, val stopId: String?)

/**
 * Ecrã principal: mapa (satélite ou ruas) centrado na posição atual.
 * Tocar numa paragem ou em qualquer sítio mostra as 3 opções mais rápidas para lá chegar,
 * ou as que chegam a tempo de uma hora escolhida (hoje ou amanhã).
 * Os autocarros aparecem na posição prevista pelo horário.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun MapHome(vm: TutViewModel, data: TransitData, requestLocation: () -> Unit, onOpenMissions: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val density = ctx.resources.displayMetrics.density
    val loc by vm.location.collectAsStateWithLifecycle()
    val journey by vm.mapJourney.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val game by vm.game.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val nowMin = now.hour * 60 + now.minute

    var satellite by rememberSaveable { mutableStateOf(true) }
    var showBuses by rememberSaveable { mutableStateOf(true) }
    var follow by remember { mutableStateOf(true) }
    var target by remember { mutableStateOf<MapTarget?>(null) }
    var targetName by remember { mutableStateOf<String?>(null) }
    var arriveBy by remember { mutableStateOf<Int?>(null) }
    var departAt by remember { mutableStateOf<Int?>(null) }
    // ida e volta: hora a que conta voltar (nulo = sugerida) e se o painel aberto é o da volta guardada
    var roundTrip by remember { mutableStateOf(false) }
    var returnAt by remember { mutableStateOf<Int?>(null) }
    val plannedReturn by vm.plannedReturn.collectAsStateWithLifecycle()
    // o painel aberto é o da volta guardada (destino = ponto de onde se partiu)
    val openedReturn = plannedReturn?.let { pr -> target?.let { it.stopId == null && it.lat == pr.toLat && it.lon == pr.toLon } } == true
    var dayOffset by remember { mutableIntStateOf(0) }
    var selectedIdx by remember { mutableIntStateOf(0) }
    var busInfo by remember { mutableStateOf<BusPosition?>(null) }
    var buses by remember { mutableStateOf<List<BusPosition>>(emptyList()) }
    var lastFramed by remember { mutableStateOf<Any?>(null) }

    val request by vm.mapTargetRequest.collectAsStateWithLifecycle()
    LaunchedEffect(request) {
        val p = request ?: return@LaunchedEffect
        val lat = p.lat; val lon = p.lon
        target = if (lat != null && lon != null) MapTarget(lat, lon, null)
            else data.stops[p.stopId]?.let { MapTarget(it.lat, it.lon, it.id) }
        targetName = p.name
        vm.consumeMapTarget()
    }
    // ao começar uma missão, fecha o painel para mostrar a barra da missão
    val activeKey = game.active?.let { it.firstTripId + it.departure }
    fun closePanel() { target = null; arriveBy = null; departAt = null; dayOffset = 0; roundTrip = false; returnAt = null; follow = true }
    LaunchedEffect(activeKey) {
        if (activeKey != null) { if (openedReturn) vm.clearPlannedReturn(); closePanel() }
    }
    LaunchedEffect(target) { roundTrip = false; returnAt = null }
    val hasLoc = loc != null
    val result: TripResult? = remember(target, arriveBy, departAt, dayOffset, hasLoc, data) {
        target?.let { t -> vm.planTrip(t.lat, t.lon, t.stopId, arriveBy, dayOffset, departAt) }
    }
    LaunchedEffect(result) { selectedIdx = 0 }
    val selected = result?.options?.getOrNull(selectedIdx)
    // opção confirmada com "OK": o painel encolhe para uma barra e o percurso fica no mapa
    var confirmed by remember { mutableStateOf(false) }
    LaunchedEffect(target, arriveBy, departAt, dayOffset) { confirmed = false }
    // ida e volta: opções para regressar do destino ao sítio onde estou, a sair à hora indicada
    val returnTime = returnAt ?: selected?.let { MapTrip.defaultReturn(it.arriveAt) }
    val returnResult: TripResult? = remember(target, roundTrip, returnTime, dayOffset, hasLoc, data) {
        val t = target
        if (roundTrip && t != null && returnTime != null) vm.planReturn(t.lat, t.lon, returnTime, dayOffset) else null
    }
    // tempo real: se o autocarro da opção à vista estiver para passar, pergunta-se por ele (o servidor é que pergunta à Barraqueiro)
    LaunchedEffect(selected, dayOffset, nowMin) { vm.watchLive(selected?.journey?.takeIf { dayOffset == 0 }) }

    // autocarros previstos: atualiza a cada 5 s
    LaunchedEffect(showBuses, data, live) {
        while (showBuses) { buses = vm.predictedBuses(); delay(5_000) }
        buses = emptyList()
    }

    val stopLines = remember(data) { data.stops.keys.associateWith { data.linesAtStop(it) } }
    val stopsOverlay = remember { StopsOverlay(density) }
    val busOverlay = remember { BusOverlay(density) }
    stopsOverlay.onTap = { id -> data.stops[id]?.let { s -> target = MapTarget(s.lat, s.lon, s.id); targetName = null; busInfo = null } }
    busOverlay.onTap = { busInfo = it }

    val map = remember {
        Configuration.getInstance().userAgentValue = ctx.packageName
        Configuration.getInstance().osmdroidBasePath = ctx.cacheDir.resolve("osmdroid")
        Configuration.getInstance().osmdroidTileCache = ctx.cacheDir.resolve("osmdroid/tiles")
        MapView(ctx).apply {
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(16.0)
            controller.setCenter(CENTER)
            minZoomLevel = 12.0
            maxZoomLevel = 19.0
        }
    }
    val labels = remember {
        listOf(ROAD_LABELS, PLACE_LABELS).map { src ->
            TilesOverlay(MapTileProviderBasic(ctx, src), ctx).apply {
                loadingBackgroundColor = android.graphics.Color.TRANSPARENT
                loadingLineColor = android.graphics.Color.TRANSPARENT
            }
        }
    }
    val tapOverlay = remember {
        MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                target = MapTarget(p.latitude, p.longitude, null); targetName = null; busInfo = null; return true
            }
            override fun longPressHelper(p: GeoPoint) = false
        })
    }
    // arrastar o mapa deixa de seguir a posição
    DisposableEffect(map) {
        map.setOnTouchListener { _, ev -> if (ev.action == MotionEvent.ACTION_MOVE && ev.pointerCount >= 1) follow = false; false }
        onDispose { map.setOnTouchListener(null) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) { Lifecycle.Event.ON_RESUME -> map.onResume(); Lifecycle.Event.ON_PAUSE -> map.onPause(); else -> {} }
        }
        lifecycle.addObserver(obs)
        map.onResume()
        onDispose { lifecycle.removeObserver(obs); map.onPause(); labels.forEach { it.onDetach(map) }; map.onDetach() }
    }
    LaunchedEffect(satellite) {
        map.setTileSource(if (satellite) SATELLITE else TileSourceFactory.MAPNIK)
    }
    // fixa a posição: segue o utilizador enquanto não arrastar o mapa nem escolher destino
    LaunchedEffect(loc, follow) {
        val l = loc ?: return@LaunchedEffect
        if (follow && target == null) {
            val here = GeoPoint(l.latitude, l.longitude)
            map.controller.animateTo(here)
        }
    }

    Box(modifier) {
        AndroidView(factory = { map }, modifier = Modifier.fillMaxSize(), update = { mv ->
            mv.overlays.clear()
            if (satellite) mv.overlays.addAll(labels)
            mv.overlays.add(tapOverlay)
            val j = journey.takeIf { target == null }
            val opt = selected
            val optJourney = opt?.journey
            val drawJourney = optJourney ?: j
            val onRoute = drawJourney?.legs?.flatMap { data.legStops(it) }?.toSet().orEmpty()

            // percursos das linhas (discretos)
            for ((_, shape) in data.shapes) {
                val color = parseColor(data.lines[shape.lineId]?.color ?: "#888888").toArgbInt()
                mv.overlays.add(polyline(mv, shape.points.map { GeoPoint(it.first, it.second) },
                    withAlpha(color, if (drawJourney != null || opt != null) 60 else 140), 3.5f * density))
            }

            // opção escolhida / viagem
            val me = loc?.let { GeoPoint(it.latitude, it.longitude) }
            // a pé: pelas ruas (se não houver caminho conhecido, linha reta)
            fun walkLine(mv: MapView, pts: List<GeoPoint>, density: Float): Polyline {
                val a = pts.first(); val b = pts.last()
                val r = vm.walkRoute(a.latitude, a.longitude, b.latitude, b.longitude)
                return walkPolyline(mv, r?.points?.map { GeoPoint(it.first, it.second) } ?: pts, density)
            }
            val t = target
            val tPoint = t?.let { GeoPoint(it.lat, it.lon) }
            if (opt != null && opt.isWalk && me != null && tPoint != null) {
                mv.overlays.add(walkLine(mv, listOf(me, tPoint), density))
            }
            drawJourney?.let { jj ->
                if (me != null) data.stops[jj.boardingStopId]?.let { mv.overlays.add(walkLine(mv, listOf(me, gp(it)), density)) }
                jj.legs.forEachIndexed { i, leg ->
                    if (i > 0 && jj.legs[i - 1].toStopId != leg.fromStopId) {
                        val a = data.stops[jj.legs[i - 1].toStopId]; val b = data.stops[leg.fromStopId]
                        if (a != null && b != null) mv.overlays.add(walkLine(mv, listOf(gp(a), gp(b)), density))
                    }
                    val color = parseColor(data.lines[leg.trip.lineId]?.color ?: "#1565C0").toArgbInt()
                    val pts = data.legPath(leg).map { GeoPoint(it.first, it.second) }
                    mv.overlays.add(polyline(mv, pts, 0xDD000000.toInt(), 11f * density))
                    mv.overlays.add(polyline(mv, pts, color, 7f * density))
                }
                if (optJourney != null && tPoint != null && t.stopId == null) {
                    data.stops[jj.alightingStopId]?.let { mv.overlays.add(walkLine(mv, listOf(gp(it), tPoint), density)) }
                }
            }

            // paragens
            stopsOverlay.items = data.stops.values.map { s ->
                val lines = stopLines[s.id].orEmpty()
                StopDraw(
                    stop = s,
                    colors = lines.map { parseColor(it.color).toArgbInt() }.ifEmpty { listOf(0xFF888888.toInt()) },
                    emphasis = when {
                        s.id == t?.stopId -> 3
                        drawJourney != null && (s.id == drawJourney.boardingStopId || s.id == drawJourney.alightingStopId) -> 3
                        s.id in onRoute -> 2
                        s.id in user.favoriteStopIds -> 1
                        else -> 0
                    },
                    favorite = s.id in user.favoriteStopIds,
                    big = s.id == "TERM",
                )
            }.sortedBy { it.emphasis }
            stopsOverlay.dimOthers = drawJourney != null
            mv.overlays.add(stopsOverlay)

            // destino num ponto qualquer
            if (t != null && t.stopId == null && tPoint != null) {
                mv.overlays.add(Marker(mv).apply {
                    position = tPoint
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = dot(0xFFFF3D7F.toInt(), (22 * density).toInt(), android.graphics.Color.WHITE, (3 * density).toInt())
                    setOnMarkerClickListener { _, _ -> true }
                })
            }

            // autocarros (previstos)
            busOverlay.items = if (showBuses) buses.map { b ->
                val short = data.lines[b.trip.lineId]?.shortName ?: "?"
                val color = parseColor(data.lines[b.trip.lineId]?.color ?: "#888").toArgbInt()
                if (b.waiting) {
                    // parados à espera no mesmo sítio (o Terminal): em coluna, por ordem de partida, para se lerem todos
                    val slot = buses.count { it.waiting && it.nextStopId == b.nextStopId &&
                        (it.nextTime < b.nextTime || (it.nextTime == b.nextTime && it.trip.lineId < b.trip.lineId)) }
                    BusDraw(b, "$short · sai ${formatTime(b.nextTime)}", color, slot + 1)
                } else BusDraw(b, short + (b.delayMin?.let { if (it > 0) " +$it" else " 📡" } ?: ""), color)
            } else emptyList()
            mv.overlays.add(busOverlay)

            // eu
            me?.let { p ->
                mv.overlays.add(Marker(mv).apply {
                    position = p
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = dot(0xFF00E5FF.toInt(), (20 * density).toInt(), android.graphics.Color.WHITE, (3 * density).toInt())
                    setOnMarkerClickListener { _, _ -> true }
                })
            }

            // enquadrar a opção escolhida
            val frameKey: Any? = opt ?: j
            if (frameKey != null && frameKey != lastFramed) {
                lastFramed = frameKey
                val pts = buildList {
                    drawJourney?.legs?.forEach { leg -> data.legPath(leg).forEach { add(GeoPoint(it.first, it.second)) } }
                    me?.let(::add); tPoint?.let(::add)
                }
                if (pts.size >= 2) mv.post { mv.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.5f), true) }
            } else if (frameKey == null) lastFramed = null
            mv.invalidate()
        })

        // ---- topo: nível + camadas ----
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(10.dp),
            verticalAlignment = Alignment.Top) {
            LevelPill(vm, onOpenMissions)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MapToggle(if (satellite) "🗺 Mapa" else "🛰 Satélite") { satellite = !satellite }
                MapToggle(if (showBuses) "🚌 Autocarros ✓" else "🚌 Autocarros") { showBuses = !showBuses; busInfo = null }
            }
        }

        // ---- baixo: centrar + painel ----
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                Text("Imagens © Esri · Mapa © OpenStreetMap" + if (showBuses) " · 🚌 posição prevista pelo horário" else "",
                    Modifier.weight(1f).background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall, color = Color.White)
                FloatingActionButton(
                    onClick = {
                        follow = true
                        loc?.let { map.controller.animateTo(GeoPoint(it.latitude, it.longitude), 16.5, 600L) } ?: vm.refreshLocation()
                    },
                    containerColor = if (follow) Neon.Cyan else MaterialTheme.colorScheme.surface,
                    modifier = Modifier.padding(start = 8.dp),
                ) { Text("◎", fontSize = 26.sp, color = if (follow) Neon.Night else Neon.Cyan) }
            }
            when {
                busInfo != null -> BusCard(data, busInfo!!, nowMin) { busInfo = null }
                target != null && confirmed && selected != null -> ChosenBar(
                    data, selected,
                    destName = targetName ?: target!!.stopId?.let { data.stops[it]?.name } ?: result?.destStopId?.let { data.stops[it]?.name } ?: "destino",
                    tomorrow = dayOffset == 1,
                    onChange = { confirmed = false },
                    onClose = { closePanel() },
                )
                target != null -> TripPanel(
                    vm, data, target!!, targetName, result, selectedIdx, { selectedIdx = it },
                    arriveBy, { arriveBy = it }, dayOffset, { dayOffset = it }, live,
                    departAt = departAt, setDepartAt = { departAt = it },
                    roundTrip = roundTrip.takeIf { !openedReturn }, setRoundTrip = { roundTrip = it },
                    returnTime = returnTime, setReturnAt = { returnAt = it }, returnResult = returnResult,
                    favorite = target!!.stopId in user.favoriteStopIds, hasLocation = hasLoc,
                    requestLocation = requestLocation, nowMin = nowMin,
                    onConfirm = { if (openedReturn) vm.clearPlannedReturn(); confirmed = true; follow = true },
                    onClose = { closePanel() },
                )
                game.active != null && !Game.isExpired(game.active!!, now.toLocalDate(), nowMin) -> MissionBar(vm, data, game.active!!, nowMin, live)
                plannedReturn?.takeIf { it.epochDay == now.toLocalDate().toEpochDay() } != null -> ReturnBar(
                    plannedReturn!!, nowMin,
                    onOpen = {
                        val pr = plannedReturn!!
                        vm.showOnMap(null)
                        target = MapTarget(pr.toLat, pr.toLon, null); targetName = "Volta"
                        arriveBy = null; dayOffset = 0; departAt = pr.departAt.takeIf { it > nowMin }
                        busInfo = null
                    },
                    onDismiss = { vm.clearPlannedReturn() },
                )
                journey != null -> Card(Modifier.padding(10.dp).fillMaxWidth()) {
                    val jj = journey!!
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        jj.legs.forEach { LineBadge(data.lines[it.trip.lineId], Modifier.padding(end = 6.dp)) }
                        Text("${formatTime(jj.departure)} ${data.stops[jj.boardingStopId]?.name} → ${formatTime(jj.arrival)}",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        TextButton(onClick = { vm.showOnMap(null) }) { Text("Limpar") }
                    }
                }
                !LocationHelper.hasPermission(ctx) || loc == null -> Card(Modifier.padding(10.dp).fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(if (!LocationHelper.hasPermission(ctx)) "Para mostrar onde está e como chegar aos sítios, a app precisa da localização."
                            else "A procurar a sua localização…", style = MaterialTheme.typography.bodyMedium)
                        if (!LocationHelper.hasPermission(ctx)) Button(onClick = requestLocation, Modifier.padding(top = 8.dp)) { Text("Permitir localização") }
                    }
                }
                else -> Card(Modifier.padding(10.dp).fillMaxWidth()) {
                    Text("👆 Toque numa paragem ou em qualquer sítio do mapa para ver como lá chegar.",
                        Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Painéis por cima do mapa: meio transparentes, para se continuar a ver o percurso escolhido por trás. */
@Composable
private fun glassCard() = CardDefaults.cardColors(containerColor = Neon.SurfaceHigh.copy(alpha = 0.72f))

/** Opção confirmada com "OK" (a pé, ou de autocarro para amanhã): barra pequena, com o percurso desenhado no mapa. */
@Composable
private fun ChosenBar(data: TransitData, o: TripOption, destName: String, tomorrow: Boolean, onChange: () -> Unit, onClose: () -> Unit) {
    Card(Modifier.padding(10.dp).fillMaxWidth().border(2.dp, Neon.Cyan, RoundedCornerShape(12.dp)), colors = glassCard()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 2.dp)) {
            val j = o.journey
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (j == null) Text("🚶", Modifier.padding(end = 6.dp))
                else j.legs.forEach { LineBadge(data.lines[it.trip.lineId], Modifier.padding(end = 6.dp)) }
                Text("▶ $destName", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 1)
            }
            Text(
                (if (tomorrow) "Amanhã · " else "") +
                    (if (j == null) "A pé, ${o.walkOnlyMin ?: o.durationMin} min"
                    else "Apanhar em ${data.stops[j.boardingStopId]?.name} às ${formatTime(j.departure)}") +
                    " · chegada às ${formatTime(o.arriveAt)}",
                style = MaterialTheme.typography.bodySmall, color = Neon.Muted, modifier = Modifier.padding(top = 2.dp, end = 8.dp), maxLines = 2)
            Row {
                TextButton(onClick = onChange) { Text("Outras opções") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Terminar") }
            }
        }
    }
}

/** Missão ativa no mapa: estado detetado pelo GPS. */
/** Volta guardada numa ida e volta: lembra a hora e abre as opções de regresso. */
@Composable
private fun ReturnBar(pr: PlannedReturn, nowMin: Int, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.padding(10.dp).fillMaxWidth().border(2.dp, Neon.Cyan, RoundedCornerShape(12.dp)), colors = glassCard()) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("↩ Volta de ${pr.fromName}", fontWeight = FontWeight.Bold, maxLines = 1)
                val wait = pr.departAt - nowMin
                Text(if (wait > 0) "Sair às ${formatTime(pr.departAt)} (daqui a ${if (wait >= 60) "${wait / 60} h ${wait % 60} min" else "$wait min"})"
                    else "Era para sair às ${formatTime(pr.departAt)}: veja os próximos autocarros.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onOpen) { Text("Ver opções") }
            TextButton(onClick = onDismiss) { Text("✕") }
        }
    }
}

@Composable
private fun MissionBar(vm: TutViewModel, data: TransitData, m: ActiveMission, nowMin: Int, live: LiveDelays) {
    Card(Modifier.padding(10.dp).fillMaxWidth().border(2.dp, Neon.Pink, RoundedCornerShape(12.dp))) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                m.lineIds.forEach { LineBadge(data.lines[it], Modifier.padding(end = 6.dp)) }
                Text("▶ ${m.destName}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                Text(m.boardedAt?.let { "entrou ${formatTime(it)}" } ?: "${formatTime(m.departure)} em ${data.stops[m.boardingStopId]?.name}",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            Text(missionStatus(data, m), style = MaterialTheme.typography.bodySmall, color = Neon.Muted, modifier = Modifier.padding(top = 4.dp))
            missionLiveLabel(m, live)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Neon.Gold, fontWeight = FontWeight.Bold) }
            OccupancyAsk(m, vm)
            if (m.boardedAt == null && m.checkedIn && nowMin >= Game.noShowFrom(m, live[m.firstTripId]?.delayMin ?: 0)) {
                OutlinedButton(onClick = vm::reportNoShow, modifier = Modifier.padding(top = 4.dp)) { Text("⚠️ O autocarro não passou") }
            }
        }
    }
}

@Composable
private fun LevelPill(vm: TutViewModel, onClick: () -> Unit) {
    val game by vm.game.collectAsStateWithLifecycle()
    val lvl = Game.level(game.xp)
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(Neon.Sunset).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("NÍVEL ${lvl.level}", style = GameTitle.copy(fontSize = 14.sp), color = Color.White)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.width(54.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.3f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(lvl.progress).background(Color.White))
        }
    }
}

@Composable
private fun MapToggle(label: String, onClick: () -> Unit) {
    Text(label, Modifier.clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.65f))
        .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(18.dp)).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 7.dp), color = Color.White, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun BusCard(data: TransitData, b: BusPosition, nowMin: Int, onClose: () -> Unit) {
    Card(Modifier.padding(10.dp).fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LineBadge(data.lines[b.trip.lineId], Modifier.padding(end = 8.dp))
            Column(Modifier.weight(1f)) {
                Text((if (b.waiting) "Parado. Sai de ${data.stops[b.nextStopId]?.name} às ${formatTime(b.nextTime)}"
                      else "Próxima paragem: ${data.stops[b.nextStopId]?.name} às ${formatTime(b.nextTime)}") +
                    " (daqui a ${(b.nextTime - nowMin).coerceAtLeast(0)} min)", style = MaterialTheme.typography.bodyMedium)
                val d = b.delayMin
                Text(when {
                    b.waiting -> "Pelo horário, não é GPS: entre voltas o autocarro espera aqui, mas pode ir fazer outra linha."

                    d == null -> "Posição prevista pelo horário, não é GPS: o autocarro pode vir atrasado."
                    b.gps -> "📡 Em direto: ${RealTime.delayText(d)}. Posição do GPS do autocarro, vista há instantes."
                    else -> "📡 Em direto: ${RealTime.delayText(d)} nesta volta. Posição estimada com esse atraso."
                }, style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = onClose) { Text("✕") }
        }
    }
}

/** Painel do destino: as 3 opções, "Sair agora" / "Chegar às…", hoje ou amanhã. */
@Composable
private fun TripPanel(
    vm: TutViewModel, data: TransitData, target: MapTarget, placeName: String?, result: TripResult?,
    selectedIdx: Int, onSelect: (Int) -> Unit,
    arriveBy: Int?, setArriveBy: (Int?) -> Unit, dayOffset: Int, setDayOffset: (Int) -> Unit, live: LiveDelays,
    departAt: Int?, setDepartAt: (Int?) -> Unit,
    /** Ida e volta: nulo = não oferecer (é o painel da própria volta). */
    roundTrip: Boolean?, setRoundTrip: (Boolean) -> Unit, returnTime: Int?, setReturnAt: (Int) -> Unit, returnResult: TripResult?,
    favorite: Boolean, hasLocation: Boolean, requestLocation: () -> Unit, nowMin: Int, onConfirm: () -> Unit, onClose: () -> Unit,
) {
    var pickTime by remember { mutableStateOf(Pick.NONE) }
    var showDeps by remember(target) { mutableStateOf(false) }
    val start = LocalStartMission.current
    val stop = target.stopId?.let { data.stops[it] }
    val near = result?.destStopId?.let { data.stops[it] }
    val title = placeName ?: stop?.name ?: near?.let { "Perto de ${it.name}" } ?: "Ponto no mapa"
    val destName = placeName ?: stop?.name ?: near?.name ?: "destino"

    Card(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp).fillMaxWidth(), colors = glassCard()) {
        // o título (com fechar) e o botão OK ficam sempre à vista; só o meio faz scroll
        Column(Modifier.padding(12.dp).heightIn(max = 430.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("📍 $title", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2)
                if (stop != null) TextButton(onClick = { vm.toggleFavorite(stop.id) }) {
                    Text(if (favorite) "★" else "☆", style = MaterialTheme.typography.titleLarge)
                }
                TextButton(onClick = onClose) { Text("✕") }
            }
            val sel = result?.options?.getOrNull(selectedIdx)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = arriveBy == null && departAt == null, onClick = { setArriveBy(null); setDepartAt(null); setDayOffset(0) }, label = { Text("Sair agora") })
                FilterChip(selected = departAt != null && arriveBy == null, onClick = { pickTime = Pick.DEPART },
                    label = { Text(departAt?.takeIf { arriveBy == null }?.let { "Sair às ${formatTime(it)}" } ?: "⏰ Sair às…") })
                FilterChip(selected = arriveBy != null, onClick = { pickTime = Pick.ARRIVE },
                    label = { Text(arriveBy?.let { "Chegar às ${formatTime(it)}" } ?: "⏰ Chegar às…") })
            }
            if (arriveBy != null || departAt != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = dayOffset == 0, onClick = { setDayOffset(0) }, label = { Text("Hoje") })
                FilterChip(selected = dayOffset == 1, onClick = { setDayOffset(1) }, label = { Text("Amanhã") })
            }
            if (!hasLocation) {
                Text("Preciso da sua localização para calcular o caminho.", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = requestLocation) { Text("Permitir localização") }
            }
            result?.message?.let { Text(it, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium) }
            result?.options?.forEachIndexed { i, o ->
                OptionRow(data, o, i == selectedIdx, nowMin.takeIf { dayOffset == 0 }, live.takeIf { dayOffset == 0 }) { onSelect(i) }
            }
            // ida e volta: a que horas conta voltar e as opções para regressar daqui ao sítio onde está agora
            val returnOk = sel != null && returnTime != null && returnTime > sel.arriveAt
            if (roundTrip != null && sel != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = roundTrip, onClick = { setRoundTrip(!roundTrip) }, label = { Text("↩ Ida e volta") })
                    if (roundTrip && returnTime != null)
                        FilterChip(selected = true, onClick = { pickTime = Pick.RETURN }, label = { Text("Voltar às ${formatTime(returnTime)}") })
                }
                if (roundTrip && returnTime != null) {
                    if (!returnOk) Text("A hora da volta tem de ser depois de chegar (${formatTime(sel.arriveAt)}).",
                        style = MaterialTheme.typography.bodySmall, color = Neon.Pink)
                    else {
                        Text("Volta: sair de $destName a partir das ${formatTime(returnTime)}", style = MaterialTheme.typography.labelLarge,
                            color = Neon.Cyan, modifier = Modifier.padding(top = 2.dp))
                        returnResult?.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        returnResult?.options?.forEach { o -> OptionRow(data, o, false, null, null, null) }
                        Text("Com OK a volta fica guardada: no dia, o mapa mostra “↩ Volta” para ver os autocarros de regresso.",
                            style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                    }
                }
            }
            val routineStop = stop?.id ?: result?.destStopId
            if (routineStop != null && roundTrip != null && result?.options?.isNotEmpty() == true) {
                TextButton(onClick = {
                    vm.saveRoutine(Routine(
                        id = java.util.UUID.randomUUID().toString(),
                        name = "Ir para $destName",
                        destinationStopId = routineStop,
                        mode = if (arriveBy != null) RoutineMode.ARRIVE_BY else RoutineMode.NEXT,
                        time = arriveBy,
                    ))
                    vm.showToast("Guardado nos habituais: Ir para $destName" + (arriveBy?.let { " (chegar às ${formatTime(it)})" } ?: ""))
                }) { Text("💾 Guardar como habitual") }
            }
            if (stop != null) {
                TextButton(onClick = { showDeps = !showDeps }) { Text(if (showDeps) "Esconder horários ▴" else "Próximos autocarros nesta paragem ▾") }
                if (showDeps) {
                    val deps = vm.nextDepartures(stop.id, 4)
                    if (deps.isEmpty()) Text("Sem mais partidas hoje.", style = MaterialTheme.typography.bodySmall)
                    deps.forEach { d ->
                        Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(formatTime(d.time), fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp))
                            LineBadge(data.lines[d.trip.lineId], Modifier.padding(end = 6.dp))
                            val ld = live[d.trip.id]
                            val usual = ld?.let { " · 📡 ${RealTime.delayText(it.delayMin)}" }
                                ?: vm.usualDelayText(d.trip.lineId, stop.id, d.time).let { if (it.isEmpty()) "" else " · $it" }
                            Text("→ ${direction(data, d)} · ${d.time + (ld?.delayMin ?: 0) - nowMin} min$usual", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }
            }
            // confirmar a opção escolhida: de autocarro hoje começa a missão; a pé (ou para amanhã) fixa o percurso no mapa
            if (sel != null) {
                val j = sel.journey
                val returnOk = roundTrip == true && returnTime != null && returnTime > sel.arriveAt
                val saveReturn = { if (returnOk) vm.savePlannedReturn(destName, returnTime!!, dayOffset) }
                if (j != null && start != null && dayOffset == 0)
                    Button(onClick = { saveReturn(); start(j, destName, arriveBy) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("✓ OK · começar missão") }
                else Button(onClick = { saveReturn(); onConfirm() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("✓ OK") }
                if (dayOffset == 1 || sel.leaveAt - 2 > nowMin) OutlinedButton(onClick = { vm.remindTrip(sel, destName, dayOffset) }) { Text("🔔 Avisar para sair") }
            }
        }
    }
    val soon = ((nowMin + 60) / 15 * 15).coerceAtMost(23 * 60 + 45)
    when (pickTime) {
        Pick.ARRIVE -> TimePickerDialog(arriveBy ?: soon,
            onPick = { setArriveBy(it); setDepartAt(null); if (dayOffset == 0 && it <= nowMin) setDayOffset(1); pickTime = Pick.NONE },
            onDismiss = { pickTime = Pick.NONE })
        Pick.DEPART -> TimePickerDialog(departAt ?: soon,
            onPick = { setDepartAt(it); setArriveBy(null); if (dayOffset == 0 && it <= nowMin) setDayOffset(1); pickTime = Pick.NONE },
            onDismiss = { pickTime = Pick.NONE })
        Pick.RETURN -> TimePickerDialog(returnTime ?: soon, onPick = { setReturnAt(it); pickTime = Pick.NONE }, onDismiss = { pickTime = Pick.NONE })
        Pick.NONE -> {}
    }
}

/** Que hora está a ser escolhida no painel. */
private enum class Pick { NONE, ARRIVE, DEPART, RETURN }

@Composable
private fun OptionRow(data: TransitData, o: TripOption, selected: Boolean, nowMin: Int?, live: LiveDelays?, onClick: (() -> Unit)?) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.padding(vertical = 3.dp).fillMaxWidth().clip(shape)
        .background(if (selected) Neon.Cyan.copy(alpha = 0.16f) else Color.Transparent)
        .border(if (selected) 2.dp else 1.dp, if (selected) Neon.Cyan else Color.White.copy(alpha = 0.15f), shape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val j = o.journey
            if (j == null) Text("🚶 A pé", fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
            else j.legs.forEachIndexed { i, leg ->
                if (i > 0) Text(" › ", fontWeight = FontWeight.Bold)
                LineBadge(data.lines[leg.trip.lineId])
            }
            Spacer(Modifier.width(10.dp))
            Text("${formatTime(o.leaveAt)} → ${formatTime(o.arriveAt)}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${o.durationMin} min", style = MaterialTheme.typography.titleSmall, color = Neon.Cyan)
        }
        val j = o.journey
        val sub = if (j == null) "${o.walkOnlyMin} min a pé"
        else buildString {
            append("Apanhar em ").append(data.stops[j.boardingStopId]?.name).append(" às ").append(formatTime(j.departure))
            if (j.transfers > 0) append(" · mudar em ").append(data.stops[j.legs[1].fromStopId]?.name)
            append(" · 🚶 ").append(j.totalWalkMin).append(" min")
            append(" · folga ").append(BOARD_MARGIN_MIN).append(" min")
        }
        Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        if (j != null) liveLabel(live?.get(j.legs.first().trip.id), j.departure)?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = Neon.Gold, fontWeight = FontWeight.Bold)
        }
        if (nowMin != null) {
            val wait = o.leaveAt - nowMin
            Text(if (wait <= 0) "Sair já!" else "Sair daqui a $wait min", style = MaterialTheme.typography.labelSmall,
                color = if (wait <= 3) Neon.Pink else Color.White.copy(alpha = 0.7f))
        }
    }
}

/** Para onde vai o autocarro a partir desta paragem: nas linhas circulares, depois do ponto mais afastado vai para o Terminal. */
private fun direction(data: TransitData, d: Departure): String {
    val sts = d.trip.stopTimes
    val first = data.stops[sts.first().stopId] ?: return shortHeadsign(d.trip.headsign)
    val far = sts.indices.maxByOrNull { i -> data.stops[sts[i].stopId]?.let { Geo.distanceMeters(first.lat, first.lon, it.lat, it.lon) } ?: 0.0 } ?: 0
    val loop = sts.first().stopId == sts.last().stopId
    return if (loop && d.index >= far) data.stops[sts.last().stopId]?.name ?: "Terminal" else shortHeadsign(d.trip.headsign)
}

private fun shortHeadsign(h: String) = h.replace(Regex("\\s*\\(circular, volta ao Terminal\\)"), "").ifBlank { h }

private fun polyline(mv: MapView, pts: List<GeoPoint>, color: Int, width: Float) = Polyline(mv).apply {
    setPoints(pts)
    infoWindow = null
    outlinePaint.color = color; outlinePaint.strokeWidth = width
    outlinePaint.strokeCap = Paint.Cap.ROUND; outlinePaint.strokeJoin = Paint.Join.ROUND
    setOnClickListener { _, _, _ -> false }
}

private fun walkPolyline(mv: MapView, pts: List<GeoPoint>, density: Float) = Polyline(mv).apply {
    setPoints(pts)
    infoWindow = null
    outlinePaint.apply {
        color = android.graphics.Color.WHITE; strokeWidth = 5f * density
        pathEffect = DashPathEffect(floatArrayOf(7f * density, 6f * density), 0f)
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        setShadowLayer(3f * density, 0f, 0f, android.graphics.Color.BLACK)
    }
    setOnClickListener { _, _, _ -> false }
}

private data class StopDraw(val stop: Stop, val colors: List<Int>, val emphasis: Int, val favorite: Boolean, val big: Boolean)

/**
 * Desenha as paragens diretamente no mapa: círculo dividido pelas cores das linhas,
 * contorno branco e nome com contorno escuro (legível sobre satélite ou ruas).
 */
private class StopsOverlay(private val density: Float) : Overlay() {
    var items: List<StopDraw> = emptyList()
    var dimOthers = false
    var onTap: (String) -> Unit = {}

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textSize = 12.5f * density
    }
    private val textHalo = Paint(textFill).apply {
        color = 0xF0101018.toInt(); style = Paint.Style.STROKE; strokeWidth = 3.5f * density; strokeJoin = Paint.Join.ROUND
    }
    private val pt = Point()
    private val oval = RectF()

    private fun radius(zoom: Double, d: StopDraw): Float {
        val base = when {
            zoom >= 17 -> 11f
            zoom >= 15.5 -> 9f
            zoom >= 14 -> 7f
            else -> 5f
        }
        val k = when (d.emphasis) { 3 -> 1.45f; 2 -> 1.2f; else -> 1f } * if (d.big) 1.3f else 1f
        return base * k * density
    }

    override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
        if (shadow) return
        val proj = mv.projection
        val zoom = mv.zoomLevelDouble
        val labels = mutableListOf<RectF>()
        for (d in items) {
            proj.toPixels(GeoPoint(d.stop.lat, d.stop.lon), pt)
            val r = radius(zoom, d)
            val alpha = if (dimOthers && d.emphasis < 2) 130 else 255
            ring.color = when {
                d.emphasis == 3 -> 0xFFFFEB3B.toInt()
                d.favorite -> 0xFFFFC107.toInt()
                else -> android.graphics.Color.WHITE
            }
            ring.alpha = alpha
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r + 2.5f * density, ring)
            oval.set(pt.x - r, pt.y - r, pt.x + r, pt.y + r)
            val sweep = 360f / d.colors.size
            d.colors.forEachIndexed { i, col ->
                fill.color = col; fill.alpha = alpha
                c.drawArc(oval, -90f + i * sweep, sweep, true, fill)
            }
            fill.color = 0xFF101018.toInt(); fill.alpha = alpha
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r * 0.38f, fill)
        }
        for (d in items.sortedByDescending { it.emphasis + if (it.big) 2 else 0 }) {
            val show = d.emphasis >= 2 || d.big || zoom >= 16.5 || (zoom >= 15 && d.emphasis >= 1)
            if (!show) continue
            proj.toPixels(GeoPoint(d.stop.lat, d.stop.lon), pt)
            val r = radius(zoom, d)
            val name = if (d.stop.name.length > 34) d.stop.name.take(32) + "…" else d.stop.name
            val w = textFill.measureText(name)
            val x = pt.x + r + 5f * density
            val y = pt.y + textFill.textSize * 0.35f
            val box = RectF(x - 2, y - textFill.textSize, x + w + 2, y + 4)
            if (labels.any { RectF.intersects(it, box) }) continue
            labels += box
            c.drawText(name, x, y, textHalo)
            c.drawText(name, x, y, textFill)
        }
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mv: MapView): Boolean {
        val proj = mv.projection
        var best: StopDraw? = null
        var bestD = 26f * density
        for (d in items) {
            proj.toPixels(GeoPoint(d.stop.lat, d.stop.lon), pt)
            val dist = hypot(pt.x - e.x, pt.y - e.y)
            if (dist < bestD) { bestD = dist; best = d }
        }
        best?.let { onTap(it.stop.id); mv.invalidate() }
        return best != null
    }
}

/** [slot] > 0: autocarro parado; fica desenhado [slot] etiquetas acima do ponto, para vários no mesmo sítio não se taparem. */
private data class BusDraw(val bus: BusPosition, val label: String, val color: Int, val slot: Int = 0)

/**
 * Autocarros na posição prevista: etiqueta com o número da linha e a cor da linha.
 * Os que estão parados à espera da próxima partida têm fundo branco e o contorno da cor da linha.
 */
private class BusOverlay(private val density: Float) : Overlay() {
    var items: List<BusDraw> = emptyList()
    var onTap: (BusPosition) -> Unit = {}
    private val pt = Point()
    private val box = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * density; color = android.graphics.Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textSize = 12f * density; textAlign = Paint.Align.CENTER
    }

    private val h get() = 22f * density

    /** Ponto do ecrã onde fica a etiqueta (os parados sobem [BusDraw.slot] etiquetas acima do sítio onde estão). */
    private fun place(d: BusDraw, mv: MapView) {
        mv.projection.toPixels(GeoPoint(d.bus.lat, d.bus.lon), pt)
        pt.y -= (d.slot * (h + 3f * density)).toInt()
    }

    override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
        if (shadow) return
        for (d in items) {
            place(d, mv)
            val label = "🚌${d.label}"
            val w = text.measureText(label) + 12f * density
            box.set(pt.x - w / 2, pt.y - h / 2, pt.x + w / 2, pt.y + h / 2)
            val parked = d.bus.waiting
            fill.color = if (parked) android.graphics.Color.WHITE else d.color
            fill.setShadowLayer(4f * density, 0f, 1f * density, 0x99000000.toInt())
            border.color = if (parked) d.color else android.graphics.Color.WHITE
            c.drawRoundRect(box, h / 2, h / 2, fill)
            c.drawRoundRect(box, h / 2, h / 2, border)
            text.color = if (parked || luminance(d.color) > 0.6) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            c.drawText(label, pt.x.toFloat(), pt.y + text.textSize * 0.36f, text)
        }
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mv: MapView): Boolean {
        var best: BusDraw? = null
        var bestD = 28f * density
        for (d in items) {
            place(d, mv)
            val dist = hypot(pt.x - e.x, pt.y - e.y)
            if (dist < bestD) { bestD = dist; best = d }
        }
        best?.let { onTap(it.bus) }
        return best != null
    }

    private fun luminance(c: Int): Double {
        val r = (c shr 16 and 0xFF) / 255.0; val g = (c shr 8 and 0xFF) / 255.0; val b = (c and 0xFF) / 255.0
        return 0.299 * r + 0.587 * g + 0.114 * b
    }
}

private fun gp(s: Stop) = GeoPoint(s.lat, s.lon)

private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

private fun Color.toArgbInt(): Int =
    android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

private fun dot(fill: Int, sizePx: Int, stroke: Int, strokePx: Int) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(fill)
    setStroke(strokePx, stroke)
    setSize(sizePx, sizePx)
}
