package pt.tut.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import pt.tut.app.TutViewModel
import pt.tut.core.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinesScreen(vm: TutViewModel, modifier: Modifier = Modifier) {
    val data by vm.transit.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val notif by vm.notificationsEnabled.collectAsStateWithLifecycle()
    val d = data ?: return
    val ctx = LocalContext.current
    var selectedLine by remember { mutableStateOf<String?>(null) }
    var selectedStop by remember { mutableStateOf<String?>(null) }
    var dayType by remember { mutableStateOf(vm.dayType()) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importData(uri) { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        SampleDataBanner(d)
        Text("Linhas", style = MaterialTheme.typography.titleLarge)
        d.lines.values.sortedBy { it.shortName }.forEach { line ->
            ListItem(
                modifier = Modifier.clickable { selectedLine = if (selectedLine == line.id) null else line.id; selectedStop = null },
                leadingContent = { LineBadge(line) },
                headlineContent = { Text(line.name) },
            )
            if (selectedLine == line.id) {
                Row(Modifier.padding(start = 16.dp)) {
                    listOf(DayType.WEEKDAY to "Úteis", DayType.SATURDAY to "Sábado", DayType.SUNDAY_HOLIDAY to "Dom./Feriado").forEach { (t, l) ->
                        FilterChip(selected = dayType == t, onClick = { dayType = t }, label = { Text(l) }, modifier = Modifier.padding(end = 6.dp))
                    }
                }
                // Paragens de cada sentido
                val trips = d.trips.filter { it.lineId == line.id }
                trips.groupBy { it.headsign }.forEach { (headsign, ts) ->
                    Text("Direção $headsign", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                    val stopsSeq = ts.first().stopTimes.map { it.stopId }
                    stopsSeq.distinct().forEach { sid ->
                        val key = "$headsign|$sid"
                        Row(
                            Modifier.fillMaxWidth().clickable { selectedStop = if (selectedStop == key) null else key }
                                .padding(start = 24.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("• ${d.stops[sid]?.name ?: sid}", Modifier.weight(1f))
                            val fav = sid in user.favoriteStopIds
                            IconButton(onClick = { vm.toggleFavorite(sid) }) {
                                Icon(if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, "Favorito")
                            }
                        }
                        if (selectedStop == key) {
                            val times = ts.filter { it.dayType == dayType }
                                .flatMap { t -> t.stopTimes.filterIndexed { i, st -> st.stopId == sid && i < t.stopTimes.lastIndex } }
                                .map { it.time }.distinct().sorted()
                            if (times.isEmpty()) Text("Sem serviço neste dia.", Modifier.padding(start = 32.dp))
                            FlowRow(Modifier.padding(start = 32.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                times.forEach { Text(formatTime(it), style = MaterialTheme.typography.bodyMedium) }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
        }

        Text("Dados", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 24.dp))
        Text("App ${pt.tut.app.BuildConfig.VERSION_NAME} · horários ${d.version}", style = MaterialTheme.typography.bodySmall)
        if (d.source.isNotBlank()) Text(d.source, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.padding(top = 8.dp)) {
            Button(onClick = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Importar horários") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { vm.resetData() }) { Text("Repor originais") }
        }
        OutlinedButton(onClick = { vm.checkUpdates() }, modifier = Modifier.padding(top = 8.dp)) { Text("Procurar atualizações") }
        Text("Feito por Cernio Labs", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))

        Text("Sugestões inteligentes", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 24.dp))
        Text(
            "A app aprende com as suas consultas (dia, hora e sítio) para sugerir logo o percurso ao abrir, no widget e com avisos. " +
                "O histórico fica só neste telemóvel.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Text("Avisar quando for hora de sair", Modifier.weight(1f))
            Switch(checked = notif, onCheckedChange = { vm.setNotificationsEnabled(it) })
        }
        val tracking by vm.trackingIntervalSec.collectAsStateWithLifecycle()
        Text("Seguimento GPS", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            "Atualiza a posição com a app aberta e, durante uma missão, também com o ecrã desligado " +
                "(aparece uma notificação). Faz o check-in e conclui a missão sozinho. Tempo real gasta mais bateria.",
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "Desligado", 1 to "Tempo real", 5 to "5 s", 15 to "15 s", 30 to "30 s", 60 to "60 s").forEach { (v, label) ->
                FilterChip(selected = tracking == v, onClick = { vm.setTrackingIntervalSec(v) }, label = { Text(label) })
            }
        }
        Text("Consultas guardadas: ${history.size}", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { vm.clearHistory() }, enabled = history.isNotEmpty(), modifier = Modifier.padding(top = 4.dp)) {
            Text("Apagar histórico")
        }
    }
}
