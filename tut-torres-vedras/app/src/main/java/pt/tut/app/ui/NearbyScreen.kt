package pt.tut.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pt.tut.app.LocationHelper
import pt.tut.app.TutViewModel
import pt.tut.core.*

@Composable
fun NearbyScreen(vm: TutViewModel, requestLocation: () -> Unit, modifier: Modifier = Modifier) {
    val data by vm.transit.collectAsStateWithLifecycle()
    val loc by vm.location.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val error by vm.loadError.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    Column(modifier.fillMaxSize()) {
        SampleDataBanner(data)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        val d = data ?: run { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }

        if (!LocationHelper.hasPermission(ctx)) {
            Card(Modifier.padding(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Para mostrar as paragens perto de si, a app precisa da sua localização.")
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = requestLocation) { Text("Permitir localização") }
                }
            }
        }
        val l = loc
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (l == null) "A procurar a sua localização…" else "Paragens mais próximas",
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.refreshLocation() }) { Icon(Icons.Filled.MyLocation, "Atualizar localização") }
        }
        // Sem localização: mostra as favoritas (ou todas) por ordem alfabética
        val stops: List<Pair<Stop, Double?>> =
            if (l != null) d.nearestStops(l.latitude, l.longitude, limit = 8).map { it.first to it.second }
            else d.stops.values.sortedBy { it.name }.map { it to null }

        LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            items(suggestions, key = { "sug-" + it.destName }) { s ->
                SuggestionCard(s, d, now.hour * 60 + now.minute, vm::acceptSuggestion)
            }
            items(stops, key = { it.first.id }) { (stop, dist) ->
                StopCard(vm, d, stop, dist, stop.id in user.favoriteStopIds, now.hour * 60 + now.minute)
            }
        }
    }
}

@Composable
fun StopCard(vm: TutViewModel, d: TransitData, stop: Stop, distance: Double?, favorite: Boolean, nowMin: Int) {
    var expanded by remember { mutableStateOf(false) }
    val deps = remember(stop.id, nowMin, expanded, d) { vm.nextDepartures(stop.id, if (expanded) 12 else 3) }
    val live by vm.live.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { expanded = !expanded }) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stop.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (distance != null) {
                        Text("${formatDistance(distance)} · ${Geo.walkMinutes(distance)} min a pé" +
                            if (stop.approx) " · posição aproximada" else "",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row { d.linesAtStop(stop.id).forEach { LineBadge(it, Modifier.padding(start = 4.dp)) } }
                IconButton(onClick = { vm.toggleFavorite(stop.id) }) {
                    Icon(if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        if (favorite) "Remover dos favoritos" else "Adicionar aos favoritos",
                        tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (deps.isEmpty()) Text("Sem mais partidas hoje.", style = MaterialTheme.typography.bodySmall)
            deps.forEach { dep ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    LineBadge(d.lines[dep.trip.lineId])
                    val usual = vm.usualDelayText(dep.trip.lineId, stop.id, dep.time)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(dep.trip.headsign)
                        val ld = live[dep.trip.id]
                        if (ld != null) Text("📡 Em direto: ${formatTime(dep.time + ld.delayMin)} (${RealTime.delayText(ld.delayMin)})",
                            style = MaterialTheme.typography.labelSmall, color = Neon.Gold)
                        else if (usual.isNotEmpty()) Text("📊 $usual", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    val wait = dep.time - nowMin
                    Text(
                        if (wait <= 60) "${formatTime(dep.time)} ($wait min)" else formatTime(dep.time),
                        fontWeight = FontWeight.Bold,
                        color = if (wait <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            if (expanded && stop.approx && distance != null) {
                TextButton(onClick = { vm.setStopPositionHere(stop.id) }) {
                    Text("Estou nesta paragem: corrigir a localização")
                }
            }
            if (!expanded && deps.size == 3) Text("Toque para ver mais", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
