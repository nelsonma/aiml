package pt.tut.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pt.tut.app.TutViewModel
import pt.tut.core.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskScreen(vm: TutViewModel, pendingQuestion: String?, onPendingConsumed: () -> Unit, modifier: Modifier = Modifier) {
    val data by vm.transit.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    var question by rememberSaveable { mutableStateOf("") }
    var answer by remember { mutableStateOf<Answer?>(null) }
    var showSave by remember { mutableStateOf(false) }

    fun send(q: String) {
        if (q.isBlank()) return
        question = q
        answer = vm.ask(q)
    }
    LaunchedEffect(pendingQuestion, data) {
        if (pendingQuestion != null && data != null) { send(pendingQuestion); onPendingConsumed() }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        SampleDataBanner(data)
        Text("Pergunte em português", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = question, onValueChange = { question = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Ex.: Tenho de estar na escola às 14h") },
            trailingIcon = { IconButton(onClick = { send(question) }) { Icon(Icons.AutoMirrored.Filled.Send, "Perguntar") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send(question) }),
        )
        val suggestions = buildList {
            user.places.firstOrNull { TextNorm.normalize(it.name) == "escola" }?.let { add("Tenho de estar na ${it.name.lowercase()} às 14h") }
            user.places.firstOrNull { TextNorm.normalize(it.name) == "casa" }?.let { add("Para casa, quando passa o próximo?") }
            if (isEmpty()) {
                add("Tenho de estar no hospital às 10h")
                add("Quando passa o próximo para o Terminal Rodoviário?")
            }
            add("Do Castelo para o Varatojo às 9:30")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.forEach { s -> SuggestionChip(onClick = { send(s) }, label = { Text(s) }) }
        }
        if (user.places.isEmpty()) {
            Text("Dica: em Favoritos guarde sítios como \"Casa\" e \"Escola\" para os usar nas perguntas.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
        }

        val d = data
        if (d != null) {
            AnswerView(answer, d, now.hour * 60 + now.minute)
            val q = answer?.question
            if (q?.destination != null && answer?.journeys?.isNotEmpty() == true) {
                OutlinedButton(onClick = { showSave = true }) {
                    Icon(Icons.Filled.BookmarkAdd, null); Text("  Guardar como habitual")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            ManualPlanner(vm, d, user, now.hour * 60 + now.minute)
        }
    }

    val q = answer?.question
    if (showSave && q != null && q.destination != null) {
        SaveRoutineDialog(
            defaultName = question.take(40),
            onSave = { name ->
                val dest = q.destination!!
                vm.saveRoutine(
                    Routine(
                        id = vm.newId(), name = name,
                        originStopId = when (val o = q.origin) {
                            is PlaceRef.Place -> o.place.stopId
                            is PlaceRef.StopRef -> o.stop.id
                            null -> null
                        },
                        destinationPlaceId = (dest as? PlaceRef.Place)?.place?.id,
                        destinationStopId = (dest as? PlaceRef.StopRef)?.stop?.id,
                        mode = when (q.intent) { Intent.NEXT -> RoutineMode.NEXT; Intent.ARRIVE_BY -> RoutineMode.ARRIVE_BY; Intent.DEPART_AT -> RoutineMode.DEPART_AT },
                        time = q.time,
                    ),
                )
                showSave = false
            },
            onDismiss = { showSave = false },
        )
    }
}

@Composable
fun SaveRoutineDialog(defaultName: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Guardar habitual") },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Nome (ex.: Ir para a escola)") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onSave(name.trim()) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Formulário: de onde, para onde, e "próximo" / "chegar até" / "partir às". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualPlanner(vm: TutViewModel, d: TransitData, user: UserData, nowMin: Int) {
    var originStop by remember { mutableStateOf<Stop?>(null) } // null = localização atual
    var dest by remember { mutableStateOf<PlaceRef?>(null) }
    var intent by remember { mutableStateOf(Intent.NEXT) }
    var time by remember { mutableIntStateOf(((nowMin / 15) + 4) * 15 % 1440) }
    var pickOrigin by remember { mutableStateOf(false) }
    var pickDest by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<Answer?>(null) }
    var showSave by remember { mutableStateOf(false) }

    Text("Ou escolha a viagem", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = { pickOrigin = true }, modifier = Modifier.fillMaxWidth()) {
        Text("De: " + (originStop?.name ?: "a minha localização"))
    }
    if (originStop != null) TextButton(onClick = { originStop = null }) { Text("Usar a minha localização") }

    Text("Para:", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        user.places.forEach { p ->
            FilterChip(selected = (dest as? PlaceRef.Place)?.place?.id == p.id, onClick = { dest = PlaceRef.Place(p) },
                label = { Text(p.name) })
        }
        FilterChip(selected = dest is PlaceRef.StopRef, onClick = { pickDest = true },
            label = { Text((dest as? PlaceRef.StopRef)?.stop?.name ?: "Escolher paragem…") })
    }

    Row(Modifier.padding(top = 8.dp)) {
        listOf(Intent.NEXT to "Próximo", Intent.ARRIVE_BY to "Chegar até", Intent.DEPART_AT to "Partir às").forEach { (i, label) ->
            FilterChip(selected = intent == i, onClick = { intent = i }, label = { Text(label) }, modifier = Modifier.padding(end = 6.dp))
        }
    }
    if (intent != Intent.NEXT) {
        OutlinedButton(onClick = { pickTime = true }) { Text("Hora: ${formatTime(time)}") }
    }
    Button(
        enabled = dest != null,
        onClick = { answer = vm.planManual(originStop?.id, dest!!, intent, if (intent == Intent.NEXT) null else time) },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) { Text("Ver horários") }

    AnswerView(answer, d, nowMin)
    if (answer?.journeys?.isNotEmpty() == true && dest != null) {
        OutlinedButton(onClick = { showSave = true }) { Icon(Icons.Filled.BookmarkAdd, null); Text("  Guardar como habitual") }
    }

    if (pickOrigin) StopPickerDialog(d, "Paragem de partida", { originStop = it; pickOrigin = false }, { pickOrigin = false })
    if (pickDest) StopPickerDialog(d, "Paragem de destino", { dest = PlaceRef.StopRef(it); pickDest = false }, { pickDest = false })
    if (pickTime) TimePickerDialog(time, { time = it; pickTime = false }, { pickTime = false })
    if (showSave) {
        val dst = dest
        SaveRoutineDialog(
            defaultName = when (dst) { is PlaceRef.Place -> "Para ${dst.place.name}"; is PlaceRef.StopRef -> "Para ${dst.stop.name}"; null -> "" },
            onSave = { name ->
                vm.saveRoutine(Routine(
                    id = vm.newId(), name = name, originStopId = originStop?.id,
                    destinationPlaceId = (dst as? PlaceRef.Place)?.place?.id,
                    destinationStopId = (dst as? PlaceRef.StopRef)?.stop?.id,
                    mode = when (intent) { Intent.NEXT -> RoutineMode.NEXT; Intent.ARRIVE_BY -> RoutineMode.ARRIVE_BY; Intent.DEPART_AT -> RoutineMode.DEPART_AT },
                    time = if (intent == Intent.NEXT) null else time,
                ))
                showSave = false
            },
            onDismiss = { showSave = false },
        )
    }
}
