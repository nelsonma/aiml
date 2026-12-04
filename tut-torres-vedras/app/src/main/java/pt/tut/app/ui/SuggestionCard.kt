package pt.tut.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pt.tut.core.Suggestion
import pt.tut.core.TransitData
import pt.tut.core.formatTime

/** Cartão "Sugestão para agora": o percurso que a app acha que o utilizador quer fazer. */
@Composable
fun SuggestionCard(s: Suggestion, data: TransitData, nowMin: Int, onAccept: (Suggestion) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val j = s.journey ?: return
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable { if (!expanded) onAccept(s); expanded = !expanded },
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                Text("  Sugestão para agora", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineBadge(data.lines[j.legs.first().trip.lineId])
                Text("  Para ${s.destName}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            val wait = j.leaveAt - nowMin
            Text(
                "Esteja em ${data.stops[j.boardingStopId]?.name} às ${formatTime(j.departure)}" +
                    " · chega às ${formatTime(j.arriveAt)}",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                when {
                    wait <= 0 -> "Saia já!"
                    wait <= 90 -> "Saia daqui a $wait min"
                    else -> "Saia às ${formatTime(j.leaveAt)}"
                },
                color = if (wait <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(s.reason, style = MaterialTheme.typography.bodySmall)
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                val deadline = s.targetTime.takeIf { s.mode == pt.tut.core.RoutineMode.ARRIVE_BY }
                s.answer.journeys.forEachIndexed { i, jj -> JourneyCard(jj, data, i, nowMin, s.destName, deadline) }
            } else {
                LocalStartMission.current?.let { start ->
                    Button(onClick = { start(j, s.destName, s.targetTime.takeIf { s.mode == pt.tut.core.RoutineMode.ARRIVE_BY }) },
                        modifier = Modifier.padding(top = 6.dp)) { Text("▶ Começar missão") }
                }
                Text("Toque para ver detalhes e alternativas", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
