package pt.tut.app.ui

import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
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
import org.osmdroid.views.overlay.Polyline
import pt.tut.app.TutViewModel
import pt.tut.core.*

/** Centro de Torres Vedras. */
private val CENTER = GeoPoint(39.0915, -9.2600)

/**
 * Mapa (OpenStreetMap) com todas as paragens, a posição atual e a viagem escolhida:
 * troços de autocarro com a cor da linha, troços a pé a tracejado.
 */
@Composable
fun StopsMap(vm: TutViewModel, data: TransitData, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val loc by vm.location.collectAsStateWithLifecycle()
    val journey by vm.mapJourney.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    var centeredOnUser by remember { mutableStateOf(false) }
    var lastJourney by remember { mutableStateOf<Journey?>(null) }

    val map = remember {
        Configuration.getInstance().userAgentValue = ctx.packageName
        Configuration.getInstance().osmdroidBasePath = ctx.cacheDir.resolve("osmdroid")
        Configuration.getInstance().osmdroidTileCache = ctx.cacheDir.resolve("osmdroid/tiles")
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(14.5)
            controller.setCenter(CENTER)
            minZoomLevel = 11.0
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
            val stopsOnRoute = journey?.legs?.flatMap { leg -> routeStops(leg) }?.toSet().orEmpty()

            // Viagem
            journey?.let { j ->
                val walkPaint = { p: Polyline -> p.outlinePaint.apply {
                    color = android.graphics.Color.WHITE; strokeWidth = 7f; pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
                    strokeCap = Paint.Cap.ROUND
                } }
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
                    val pts = routeStops(leg).mapNotNull { data.stops[it] }.map(::gp)
                    mv.overlays.add(Polyline(mv).apply {
                        setPoints(pts)
                        outlinePaint.color = parseColor(data.lines[leg.trip.lineId]?.color ?: "#1565C0").toArgbInt()
                        outlinePaint.strokeWidth = 12f
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        title = "Linha ${data.lines[leg.trip.lineId]?.shortName} · ${formatTime(leg.departure)} → ${formatTime(leg.arrival)}"
                    })
                }
            }

            // Paragens
            val nowMin = now.hour * 60 + now.minute
            for (s in data.stops.values) {
                val lines = data.linesAtStop(s.id)
                val color = parseColor(lines.firstOrNull()?.color ?: "#888888").toArgbInt()
                val highlighted = s.id in stopsOnRoute || s.id == journey?.boardingStopId || s.id == journey?.alightingStopId
                mv.overlays.add(Marker(mv).apply {
                    position = gp(s)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = dot(color, if (highlighted) 44 else 30, if (s.id == journey?.boardingStopId) android.graphics.Color.YELLOW else android.graphics.Color.WHITE)
                    title = s.name + if (s.approx) " (posição aproximada)" else ""
                    snippet = buildString {
                        append("Linhas: ").append(lines.joinToString { it.shortName })
                        vm.nextDepartures(s.id, 3).forEach { d ->
                            append("<br>").append(formatTime(d.time)).append(" · ")
                                .append(data.lines[d.trip.lineId]?.shortName).append(" → ").append(d.trip.headsign)
                                .append(" (").append(d.time - nowMin).append(" min)")
                        }
                    }
                })
            }

            // Eu
            loc?.let { l ->
                mv.overlays.add(Marker(mv).apply {
                    position = GeoPoint(l.latitude, l.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = dot(0xFF00E5FF.toInt(), 40, android.graphics.Color.WHITE)
                    title = "Estou aqui"
                    snippet = "Precisão ${l.accuracy.toInt()} m"
                })
            }

            // Enquadramento
            val j = journey
            if (j != null && j != lastJourney) {
                lastJourney = j
                val pts = j.legs.flatMap { routeStops(it) }.mapNotNull { data.stops[it] }.map(::gp) +
                    listOfNotNull(loc?.let { GeoPoint(it.latitude, it.longitude) })
                if (pts.size >= 2) mv.post { mv.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.3f), true) }
            } else if (j == null && !centeredOnUser && loc != null) {
                centeredOnUser = true
                mv.controller.animateTo(GeoPoint(loc!!.latitude, loc!!.longitude))
            }
            mv.invalidate()
        })

        journey?.let { j ->
            Card(Modifier.align(Alignment.TopCenter).padding(10.dp).fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    j.legs.forEach { LineBadge(data.lines[it.trip.lineId], Modifier.padding(end = 6.dp)) }
                    Text("${formatTime(j.departure)} ${data.stops[j.boardingStopId]?.name} → ${formatTime(j.arrival)}",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                    TextButton(onClick = { vm.showOnMap(null) }) { Text("Limpar") }
                }
            }
        }
        if (data.hasApproxStops) {
            Text("Mapa © OpenStreetMap · algumas paragens com posição aproximada",
                Modifier.align(Alignment.BottomStart).padding(6.dp), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Paragens percorridas por um troço (da paragem de entrada à de saída). */
private fun routeStops(leg: Leg): List<String> {
    val ids = leg.trip.stopTimes.map { it.stopId }
    val from = leg.trip.stopTimes.indexOfFirst { it.stopId == leg.fromStopId && it.time == leg.departure }.takeIf { it >= 0 } ?: ids.indexOf(leg.fromStopId)
    val to = leg.trip.stopTimes.withIndex().indexOfFirst { (i, st) -> i > from && st.stopId == leg.toStopId && st.time == leg.arrival }
        .takeIf { it > from } ?: ids.lastIndexOf(leg.toStopId)
    return if (from in 0 until to) ids.subList(from, to + 1) else listOf(leg.fromStopId, leg.toStopId)
}

private fun gp(s: Stop) = GeoPoint(s.lat, s.lon)

private fun androidx.compose.ui.graphics.Color.toArgbInt(): Int =
    android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

private fun dot(fill: Int, sizePx: Int, stroke: Int) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(fill)
    setStroke(4, stroke)
    setSize(sizePx, sizePx)
}
