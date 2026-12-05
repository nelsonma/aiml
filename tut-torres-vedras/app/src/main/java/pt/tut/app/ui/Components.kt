package pt.tut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pt.tut.core.*

fun parseColor(hex: String): Color = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrDefault(Color(0xFF1565C0))

/** "📡 Em direto: 11:15 (+5 min)": hora a que o autocarro deve passar, com o atraso visto em direto nesta volta. */
fun liveLabel(d: TripDelay?, scheduled: Int, what: String = "passa às"): String? =
    d?.let { "📡 Em direto: $what ${formatTime(scheduled + it.delayMin)} (${RealTime.delayText(it.delayMin)})" }

@Composable
fun LineBadge(line: Line?, modifier: Modifier = Modifier) {
    val c = line?.let { parseColor(it.color) } ?: Color.Gray
    Box(
        modifier.background(c, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) { Text(line?.shortName ?: "?", color = if (c.luminance() > 0.5f) Color.Black else Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
}

@Composable
fun SampleDataBanner(data: TransitData?) {
    if (data != null && !data.isSample && data.hasApproxStops) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Text(
                "Horários oficiais TUT (Barraqueiro Oeste). A posição de algumas paragens é aproximada: " +
                    "quando estiver numa, abra-a e toque em \"Estou nesta paragem\".",
                Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
    if (data?.isSample == true) {
        Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
            Text(
                "Atenção: horários de EXEMPLO. Importe os horários oficiais em Linhas › Dados.",
                Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

/** Cartão com uma alternativa de viagem. */
@Composable
fun JourneyCard(j: Journey, data: TransitData, index: Int, now: Int, destName: String? = null, deadline: Int? = null) {
    fun name(id: String) = data.stops[id]?.name ?: id
    ElevatedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (index == 0) "Melhor opção" else "Alternativa $index",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.weight(1f))
                Text("${formatTime(j.leaveAt)} → ${formatTime(j.arriveAt)}", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Esteja em ${name(j.boardingStopId)} às ${formatTime(j.departure)}",
                style = MaterialTheme.typography.titleMedium,
            )
            val wait = j.leaveAt - now
            if (j.lastLeave >= now && wait <= 180) {
                Text(
                    if (wait <= 0) "Saia já!" else "Saia daqui a $wait min (às ${formatTime(j.leaveAt)})",
                    color = if (wait <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (j.walkToStopMin > 0) WalkRow("${j.walkToStopMin} min a pé até à paragem (+$BOARD_MARGIN_MIN min de folga: o autocarro pode vir adiantado)")
            j.legs.forEachIndexed { i, leg ->
                if (i > 0) {
                    val walk = j.transferWalkMin.getOrNull(i - 1) ?: 0
                    val prev = j.legs[i - 1]
                    if (walk > 0) WalkRow("$walk min a pé de ${name(prev.toStopId)} até ${name(leg.fromStopId)}")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                        Icon(Icons.Filled.SwapHoriz, null, Modifier.size(18.dp))
                        Text(" Mudar em ${name(leg.fromStopId)} (espera ${leg.departure - prev.arrival - walk} min)",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                    LineBadge(data.lines[leg.trip.lineId])
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("${formatTime(leg.departure)} ${name(leg.fromStopId)}", style = MaterialTheme.typography.bodyMedium)
                        Text("${formatTime(leg.arrival)} ${name(leg.toStopId)}  · direção ${leg.trip.headsign}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (j.walkFromStopMin > 0) WalkRow("${j.walkFromStopMin} min a pé até ao destino")
            val start = LocalStartMission.current
            val showMap = LocalShowOnMap.current
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (start != null && j.lastLeave >= now - 1) {
                    FilledTonalButton(onClick = { start(j, destName ?: name(j.alightingStopId), deadline) }) { Text("▶ Começar missão") }
                    Spacer(Modifier.width(8.dp))
                }
                if (showMap != null) OutlinedButton(onClick = { showMap(j) }) { Text("Ver no mapa") }
            }
        }
    }
}

@Composable
private fun WalkRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.size(18.dp))
        Text(" $text", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun AnswerView(answer: Answer?, data: TransitData?, now: Int, destName: String? = null, deadline: Int? = null) {
    if (answer == null || data == null) return
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) { Text(answer.summary, Modifier.padding(12.dp)) }
    answer.walkOnlyMin?.let { w ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = MaterialTheme.colorScheme.secondary)
            Text("  Todo a pé: cerca de $w min", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
        }
    }
    val q = answer.question
    val name = destName ?: when (val d = q?.destination) {
        is PlaceRef.Place -> d.place.name
        is PlaceRef.StopRef -> d.stop.name
        null -> null
    }
    val limit = deadline ?: q?.takeIf { it.intent == Intent.ARRIVE_BY }?.time
    answer.journeys.forEachIndexed { i, j -> JourneyCard(j, data, i, now, name, limit) }
}

/** Diálogo para escolher uma paragem com pesquisa por nome. */
@Composable
fun StopPickerDialog(data: TransitData, title: String, onPick: (Stop) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Procurar paragem") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(data.searchStops(query), key = { it.id }) { s ->
                        Text(s.name, Modifier.fillMaxWidth().clickable { onPick(s) }.padding(vertical = 12.dp))
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Diálogo de escolha de hora (Material 3). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(initial: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initialHour = initial / 60, initialMinute = initial % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Escolher hora") },
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

fun formatDistance(m: Double) = if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000)
