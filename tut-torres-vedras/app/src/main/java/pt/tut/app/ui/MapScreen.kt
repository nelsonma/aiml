package pt.tut.app.ui

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import pt.tut.app.TutViewModel
import pt.tut.core.*
import kotlin.math.hypot

/** Centro de Torres Vedras. */
private val CENTER = GeoPoint(39.0915, -9.2600)
private val AREA = BoundingBox(39.13, -9.20, 39.05, -9.31)

/**
 * Mapa (OpenStreetMap) com todas as paragens e os percursos reais das linhas.
 * Paragens: círculos grandes com as cores das linhas que lá passam e o nome por cima
 * (a partir de zoom 15). Tocar numa paragem abre as próximas partidas.
 * Viagem escolhida: troços de autocarro pelas ruas, com a cor da linha; a pé a tracejado.
 */
@Composable
fun StopsMap(vm: TutViewModel, data: TransitData, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val density = ctx.resources.displayMetrics.density
    val loc by vm.location.collectAsStateWithLifecycle()
    val journey by vm.mapJourney.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    vm.now.collectAsStateWithLifecycle().value // atualiza as partidas a cada minuto
    var centeredOnUser by remember { mutableStateOf(false) }
    var lastJourney by remember { mutableStateOf<Journey?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var lineFilter by remember { mutableStateOf<String?>(null) }

    val stopLines = remember(data) { data.stops.keys.associateWith { data.linesAtStop(it) } }
    val stopsOverlay = remember { StopsOverlay(density) }
    stopsOverlay.onTap = { selected = it }

    val map = remember {
        Configuration.getInstance().userAgentValue = ctx.packageName
        Configuration.getInstance().osmdroidBasePath = ctx.cacheDir.resolve("osmdroid")
        Configuration.getInstance().osmdroidTileCache = ctx.cacheDir.resolve("osmdroid/tiles")
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(15.0)
            controller.setCenter(CENTER)
            minZoomLevel = 12.0
            maxZoomLevel = 19.5
            addMapListener(object : org.osmdroid.events.MapListener {
                override fun onScroll(event: org.osmdroid.events.ScrollEvent?) = false
                override fun onZoom(event: org.osmdroid.events.ZoomEvent?) = false.also { invalidate() }
            })
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) { Lifecycle.Event.ON_RESUME -> map.onResume(); Lifecycle.Event.ON_PAUSE -> map.onPause(); else -> {} }
        }
        lifecycle.addObserver(obs)
        map.onResume()
        onDispose { lifecycle.removeObserver(obs); map.onPause(); map.onDetach() }
    }

    Box(modifier) {
        AndroidView(factory = { map }, modifier = Modifier.fillMaxSize(), update = { mv ->
            mv.overlays.clear()
            val j = journey
            val onRoute = j?.legs?.flatMap { data.legStops(it) }?.toSet().orEmpty()

            // Percursos das linhas (por baixo de tudo)
            for ((pid, shape) in data.shapes) {
                if (lineFilter != null && shape.lineId != lineFilter) continue
                val color = parseColor(data.lines[shape.lineId]?.color ?: "#888888").toArgbInt()
                mv.overlays.add(Polyline(mv).apply {
                    setPoints(shape.points.map { GeoPoint(it.first, it.second) })
                    outlinePaint.color = withAlpha(color, if (j != null) 70 else if (lineFilter != null) 230 else 150)
                    outlinePaint.strokeWidth = (if (lineFilter != null) 6f else 4f) * density
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                    outlinePaint.strokeJoin = Paint.Join.ROUND
                    id = pid
                    infoWindow = null
                })
            }

            // Viagem
            if (j != null) {
                val walkPaint = { p: Polyline ->
                    p.outlinePaint.apply {
                        color = android.graphics.Color.WHITE; strokeWidth = 4f * density
                        pathEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
                        strokeCap = Paint.Cap.ROUND
                    }
                    p.infoWindow = null
                }
                loc?.let { l ->
                    data.stops[j.boardingStopId]?.let { s ->
                        mv.overlays.add(Polyline(mv).apply { setPoints(listOf(GeoPoint(l.latitude, l.longitude), gp(s))); walkPaint(this) })
                    }
                }
                j.legs.forEachIndexed { i, leg ->
                    if (i > 0 && j.legs[i - 1].toStopId != leg.fromStopId) {
                        val a = data.stops[j.legs[i - 1].toStopId]; val b = data.stops[leg.fromStopId]
                        if (a != null && b != null) mv.overlays.add(Polyline(mv).apply { setPoints(listOf(gp(a), gp(b))); walkPaint(this) })
                    }
                    val color = parseColor(data.lines[leg.trip.lineId]?.color ?: "#1565C0").toArgbInt()
                    val pts = data.legPath(leg).map { GeoPoint(it.first, it.second) }
                    // contorno escuro para se ver bem sobre o mapa
                    mv.overlays.add(Polyline(mv).apply {
                        setPoints(pts); infoWindow = null
                        outlinePaint.color = 0xCC000000.toInt(); outlinePaint.strokeWidth = 10f * density
                        outlinePaint.strokeCap = Paint.Cap.ROUND; outlinePaint.strokeJoin = Paint.Join.ROUND
                    })
                    mv.overlays.add(Polyline(mv).apply {
                        setPoints(pts); infoWindow = null
                        outlinePaint.color = color; outlinePaint.strokeWidth = 7f * density
                        outlinePaint.strokeCap = Paint.Cap.ROUND; outlinePaint.strokeJoin = Paint.Join.ROUND
                    })
                }
            }

            // Paragens
            stopsOverlay.items = data.stops.values.mapNotNull { s ->
                val lines = stopLines[s.id].orEmpty()
                if (lineFilter != null && lines.none { it.id == lineFilter }) return@mapNotNull null
                StopDraw(
                    stop = s,
                    colors = lines.map { parseColor(it.color).toArgbInt() }.ifEmpty { listOf(0xFF888888.toInt()) },
                    emphasis = when {
                        s.id == selected -> 3
                        j != null && (s.id == j.boardingStopId || s.id == j.alightingStopId) -> 3
                        s.id in onRoute -> 2
                        s.id in user.favoriteStopIds -> 1
                        else -> 0
                    },
                    favorite = s.id in user.favoriteStopIds,
                    big = s.id == "TERM",
                )
            }.sortedBy { it.emphasis }
            stopsOverlay.dimOthers = j != null
            mv.overlays.add(stopsOverlay)

            // Eu
            loc?.let { l ->
                mv.overlays.add(Marker(mv).apply {
                    position = GeoPoint(l.latitude, l.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = dot(0xFF00E5FF.toInt(), (20 * density).toInt(), android.graphics.Color.WHITE, (3 * density).toInt())
                    title = "Estou aqui"
                    snippet = "Precisão ${l.accuracy.toInt()} m"
                })
            }

            // Enquadramento
            if (j != null && j != lastJourney) {
                lastJourney = j
                val pts = j.legs.flatMap { data.legPath(it) }.map { GeoPoint(it.first, it.second) } +
                    listOfNotNull(loc?.let { GeoPoint(it.latitude, it.longitude) })
                if (pts.size >= 2) mv.post { mv.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.3f), true) }
            } else if (j == null && !centeredOnUser && loc != null) {
                centeredOnUser = true
                val here = GeoPoint(loc!!.latitude, loc!!.longitude)
                if (AREA.contains(here)) mv.controller.animateTo(here)
            }
            mv.invalidate()
        })

        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            journey?.let { j ->
                Card(Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp).fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        j.legs.forEach { LineBadge(data.lines[it.trip.lineId], Modifier.padding(end = 6.dp)) }
                        Text("${formatTime(j.departure)} ${data.stops[j.boardingStopId]?.name} → ${formatTime(j.arrival)}",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        TextButton(onClick = { vm.showOnMap(null) }) { Text("Limpar") }
                    }
                }
            }
            // Filtro por linha
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = lineFilter == null, onClick = { lineFilter = null }, label = { Text("Todas") },
                    colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface))
                data.lines.values.sortedBy { it.shortName }.forEach { line ->
                    FilterChip(
                        selected = lineFilter == line.id,
                        onClick = { lineFilter = if (lineFilter == line.id) null else line.id },
                        label = { Text(line.shortName, fontWeight = FontWeight.Bold) },
                        leadingIcon = { Box(Modifier.size(12.dp).padding(0.dp)) { LineDot(line) } },
                        colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface),
                    )
                }
            }
        }

        // Centrar em mim
        if (loc != null) {
            SmallFloatingActionButton(
                onClick = { loc?.let { map.controller.animateTo(GeoPoint(it.latitude, it.longitude), 16.5, 600L) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = if (selected != null) 210.dp else 40.dp),
            ) { Text("◎", style = MaterialTheme.typography.titleLarge) }
        }

        selected?.let { sid -> data.stops[sid]?.let { s ->
            StopSheet(vm, data, s, stopLines[sid].orEmpty(), sid in user.favoriteStopIds,
                onClose = { selected = null }, modifier = Modifier.align(Alignment.BottomCenter))
        } }

        Text("Mapa e paragens © contribuidores OpenStreetMap",
            Modifier.align(Alignment.BottomStart).padding(6.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun LineDot(line: Line) {
    val c = parseColor(line.color)
    Surface(shape = androidx.compose.foundation.shape.CircleShape, color = c, modifier = Modifier.fillMaxSize()) {}
}

/** Cartão com as próximas partidas da paragem tocada no mapa. */
@Composable
private fun StopSheet(
    vm: TutViewModel, data: TransitData, s: Stop, lines: List<Line>, favorite: Boolean,
    onClose: () -> Unit, modifier: Modifier,
) {
    val nowMin = vm.minutesNow()
    Card(modifier.padding(10.dp).fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = { vm.toggleFavorite(s.id) }) { Text(if (favorite) "★" else "☆", style = MaterialTheme.typography.titleLarge) }
                TextButton(onClick = onClose) { Text("✕") }
            }
            Row(Modifier.padding(vertical = 4.dp)) { lines.forEach { LineBadge(it, Modifier.padding(end = 6.dp)) } }
            val deps = vm.nextDepartures(s.id, 4)
            if (deps.isEmpty()) Text("Sem mais partidas hoje.", style = MaterialTheme.typography.bodyMedium)
            deps.forEach { d ->
                Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(d.time), fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp))
                    LineBadge(data.lines[d.trip.lineId], Modifier.padding(end = 6.dp))
                    Text("daqui a ${d.time - nowMin} min", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

private data class StopDraw(val stop: Stop, val colors: List<Int>, val emphasis: Int, val favorite: Boolean, val big: Boolean)

/**
 * Desenha as paragens diretamente no mapa: círculo dividido pelas cores das linhas,
 * contorno branco e nome com contorno escuro (legível sobre qualquer fundo).
 */
private class StopsOverlay(private val density: Float) : Overlay() {
    var items: List<StopDraw> = emptyList()
    var dimOthers = false
    var onTap: (String?) -> Unit = {}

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
        // círculos
        for (d in items) {
            proj.toPixels(GeoPoint(d.stop.lat, d.stop.lon), pt)
            val r = radius(zoom, d)
            val alpha = if (dimOthers && d.emphasis < 2) 120 else 255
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
            // centro escuro: lê-se como "paragem" e não como semáforo
            fill.color = 0xFF101018.toInt(); fill.alpha = alpha
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r * 0.38f, fill)
        }
        // nomes (os mais importantes primeiro, sem sobreposição)
        for (d in items.sortedByDescending { it.emphasis + if (it.big) 2 else 0 }) {
            val show = d.emphasis >= 2 || d.big || zoom >= 16 || (zoom >= 15 && d.emphasis >= 1)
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
        onTap(best?.stop?.id)
        mv.invalidate()
        return best != null
    }
}

private fun gp(s: Stop) = GeoPoint(s.lat, s.lon)

private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

private fun androidx.compose.ui.graphics.Color.toArgbInt(): Int =
    android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

private fun dot(fill: Int, sizePx: Int, stroke: Int, strokePx: Int) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(fill)
    setStroke(strokePx, stroke)
    setSize(sizePx, sizePx)
}
