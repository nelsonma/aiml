package pt.tut.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pt.tut.app.TutViewModel
import pt.tut.core.*

@Composable
fun FavoritesScreen(vm: TutViewModel, requestLocation: () -> Unit, onAsk: (String) -> Unit, modifier: Modifier = Modifier) {
    val data by vm.transit.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val loc by vm.location.collectAsStateWithLifecycle()
    val d = data ?: return
    val nowMin = now.hour * 60 + now.minute
    var editingPlace by remember { mutableStateOf<SavedPlace?>(null) }
    var addingPlace by remember { mutableStateOf(false) }
    var routineAnswers by remember { mutableStateOf<Map<String, Answer?>>(emptyMap()) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        SampleDataBanner(d)

        // ---------- Habituais ----------
        SectionTitle("Habituais")
        if (user.routines.isEmpty()) {
            Hint("Ainda não tem habituais. Em \"Perguntar\", faça uma pergunta ou escolha uma viagem e toque em \"Guardar como habitual\".")
        }
        user.routines.forEach { r ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, style = MaterialTheme.typography.titleMedium)
                            Text(describeRoutine(r, user, d), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = {
                            if (r.originStopId == null && loc == null) requestLocation()
                            routineAnswers = routineAnswers + (r.id to vm.runRoutine(r))
                        }) { Icon(Icons.Filled.PlayArrow, "Ver horários") }
                        IconButton(onClick = { vm.deleteRoutine(r.id); routineAnswers = routineAnswers - r.id }) {
                            Icon(Icons.Filled.Delete, "Apagar")
                        }
                    }
                    routineAnswers[r.id]?.let { AnswerView(it, d, nowMin) }
                }
            }
        }

        // ---------- Os meus sítios ----------
        SectionTitle("Os meus sítios")
        Hint("Guarde sítios como Casa, Escola ou Trabalho. Pode usá-los nas perguntas: \"Tenho de estar na escola às 14h\".")
        user.places.forEach { p ->
            ListItem(
                headlineContent = { Text(p.name) },
                supportingContent = { Text("Paragem: ${d.stops[p.stopId]?.name ?: "?"}" + if (p.lat != null) " · com localização" else "") },
                leadingContent = { Icon(placeIcon(p.name), null) },
                trailingContent = {
                    Row {
                        IconButton(onClick = { onAsk("Quando passa o próximo para ${p.name.lowercase()}?") }) {
                            Icon(Icons.Filled.DirectionsBus, "Próximo autocarro para ${p.name}")
                        }
                        IconButton(onClick = { editingPlace = p }) { Icon(Icons.Filled.Edit, "Editar") }
                    }
                },
            )
        }
        OutlinedButton(onClick = { addingPlace = true }) { Icon(Icons.Filled.AddLocationAlt, null); Text("  Adicionar sítio") }

        // ---------- Paragens favoritas ----------
        SectionTitle("Paragens favoritas")
        if (user.favoriteStopIds.isEmpty()) Hint("Toque na estrela de uma paragem (em \"Perto\" ou \"Linhas\") para a guardar aqui.")
        user.favoriteStopIds.mapNotNull { d.stops[it] }.forEach { s ->
            val dist = loc?.let { Geo.distanceMeters(it.latitude, it.longitude, s.lat, s.lon) }
            StopCard(vm, d, s, dist, true, nowMin)
        }
    }

    if (addingPlace || editingPlace != null) {
        PlaceDialog(
            vm = vm, data = d, initial = editingPlace,
            currentLat = loc?.latitude, currentLon = loc?.longitude,
            onDismiss = { addingPlace = false; editingPlace = null },
        )
    }
}

@Composable
private fun SectionTitle(t: String) =
    Text(t, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 4.dp))

private fun placeIcon(name: String) = when (TextNorm.normalize(name)) {
    "casa" -> Icons.Filled.Home
    "escola", "colegio", "universidade" -> Icons.Filled.School
    "trabalho", "emprego" -> Icons.Filled.Work
    else -> Icons.Filled.Place
}

private fun describeRoutine(r: Routine, u: UserData, d: TransitData): String {
    val dest = r.destinationPlaceId?.let { id -> u.places.find { it.id == id }?.name }
        ?: r.destinationStopId?.let { d.stops[it]?.name } ?: "?"
    val from = r.originStopId?.let { d.stops[it]?.name } ?: "a minha localização"
    val mode = when (r.mode) {
        RoutineMode.NEXT -> "próximo autocarro"
        RoutineMode.ARRIVE_BY -> "chegar até às ${r.time?.let(::formatTime)}"
        RoutineMode.DEPART_AT -> "partir às ${r.time?.let(::formatTime)}"
    }
    return "De $from para $dest · $mode"
}

@Composable
private fun PlaceDialog(
    vm: TutViewModel, data: TransitData, initial: SavedPlace?,
    currentLat: Double?, currentLon: Double?, onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var stop by remember { mutableStateOf(initial?.let { data.stops[it.stopId] }) }
    var lat by remember { mutableStateOf(initial?.lat) }
    var lon by remember { mutableStateOf(initial?.lon) }
    var picking by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Novo sítio" else "Editar sítio") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Nome (Casa, Escola, …)") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Paragem: " + (stop?.name ?: "escolher…"))
                }
                if (currentLat != null && currentLon != null) {
                    TextButton(onClick = {
                        lat = currentLat; lon = currentLon
                        if (stop == null) stop = data.nearestStops(currentLat, currentLon, 1).firstOrNull()?.first
                    }) { Text("Estou aqui agora: usar a minha localização") }
                }
                if (lat != null) Text("Localização guardada: o tempo a pé até à paragem é incluído.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && stop != null, onClick = {
                vm.savePlace(SavedPlace(initial?.id ?: vm.newId(), name.trim(), stop!!.id, lat, lon))
                onDismiss()
            }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (initial != null) TextButton(onClick = { vm.deletePlace(initial.id); onDismiss() }) { Text("Apagar") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
    if (picking) StopPickerDialog(data, "Paragem mais próxima deste sítio", { stop = it; picking = false }, { picking = false })
}
