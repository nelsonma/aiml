package pt.tut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pt.tut.app.TutViewModel
import pt.tut.app.TutViewModel.BoardScope
import pt.tut.core.ActiveMission
import pt.tut.core.Game

/** Classificação online: entrar com alcunha e turma, ver a semana / sempre, todos / a minha turma / turmas. */
@Composable
fun LeaderboardCard(vm: TutViewModel, defaultName: String) {
    val online by vm.online.collectAsStateWithLifecycle()
    val board by vm.board.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text("🏆 CLASSIFICAÇÃO", style = GameTitle.copy(fontSize = 16.sp), color = Neon.Gold)
            if (!online.joined) {
                Text("Compara os teus pontos com os dos teus colegas e ajuda a medir como andam os autocarros de Torres Vedras. " +
                    "Precisas do código de convite que veio com a app.", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { edit = true }, modifier = Modifier.padding(top = 8.dp)) { Text("Entrar na classificação") }
            } else {
                LaunchedEffect(online.userId) { vm.loadBoard() }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Esta semana", board.period == "week") { vm.loadBoard(period = "week") }
                    Pill("Desde sempre", board.period == "all") { vm.loadBoard(period = "all") }
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Todos", board.scope == BoardScope.ALL) { vm.loadBoard(scope = BoardScope.ALL) }
                    if (online.groupCode != null) Pill("Turma ${online.groupCode}", board.scope == BoardScope.GROUP) { vm.loadBoard(scope = BoardScope.GROUP) }
                    Pill("Turmas", board.scope == BoardScope.GROUPS) { vm.loadBoard(scope = BoardScope.GROUPS) }
                }
                Spacer(Modifier.height(8.dp))
                when {
                    board.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    board.error != null -> {
                        Text(board.error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.loadBoard() }) { Text("Tentar outra vez") }
                    }
                    board.scope == BoardScope.GROUPS -> {
                        if (board.groups.isEmpty()) Text("Ainda não há turmas com 2 ou mais alunos com pontos.",
                            style = MaterialTheme.typography.bodySmall, color = Neon.Muted)
                        board.groups.take(30).forEach { g ->
                            BoardRow(g.rank, g.groupCode, "${g.students} alunos", "${g.xpPerStudent} XP/aluno", g.groupCode == online.groupCode)
                        }
                    }
                    else -> {
                        if (board.rows.isEmpty()) Text("Ainda ninguém tem pontos aqui. Faz uma viagem e sê o primeiro!",
                            style = MaterialTheme.typography.bodySmall, color = Neon.Muted)
                        board.rows.take(30).forEach { r -> BoardRow(r.rank, r.nickname, r.groupCode ?: "", "${r.xp} XP", r.isMe) }
                    }
                }
                Text("Contam os pontos ganhos desde que entraste na classificação. O envio é feito quando há internet.",
                    style = MaterialTheme.typography.labelSmall, color = Neon.Muted, modifier = Modifier.padding(top = 8.dp))
                Row {
                    TextButton(onClick = { edit = true }) { Text("✎ ${online.nickname}" + (online.groupCode?.let { " · $it" } ?: "")) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { confirmDelete = true }) { Text("Apagar conta online") }
                }
            }
        }
    }

    if (edit) JoinDialog(vm, online.nickname.ifBlank { defaultName.trim().split(" ").first().take(20) }, online.groupCode ?: "",
        first = !online.joined) { edit = false }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Apagar a conta online?") },
        text = { Text("A tua alcunha e os teus pontos saem da classificação. Os pontos e conquistas no telemóvel mantêm-se. " +
            "As medições de viagens já enviadas (horas de passagem dos autocarros) ficam guardadas sem ligação a ti.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.leaveOnline() }) { Text("Apagar") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(label, Modifier.clip(RoundedCornerShape(16.dp))
        .background(if (selected) Neon.Cyan else Neon.SurfaceHigh).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 6.dp),
        color = if (selected) Neon.Night else Neon.Text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
}

@Composable
private fun BoardRow(rank: Int, name: String, sub: String, value: String, me: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
            .then(if (me) Modifier.border(1.dp, Neon.Cyan, RoundedCornerShape(10.dp)) else Modifier)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(when (rank) { 1 -> "🥇"; 2 -> "🥈"; 3 -> "🥉"; else -> "$rank." }, Modifier.width(36.dp), fontWeight = FontWeight.Bold)
        Column(Modifier.weight(1f)) {
            Text(name + if (me) " (tu)" else "", fontWeight = if (me) FontWeight.Bold else FontWeight.Normal,
                color = if (me) Neon.Cyan else Neon.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.labelSmall, color = Neon.Muted)
        }
        Text(value, fontWeight = FontWeight.Bold, color = Neon.Gold)
    }
}

/** Entrar na classificação (ou mudar alcunha/turma), com o aviso do que é enviado. */
@Composable
private fun JoinDialog(vm: TutViewModel, nickname0: String, group0: String, first: Boolean, onClose: () -> Unit) {
    var nickname by remember { mutableStateOf(nickname0) }
    var group by remember { mutableStateOf(group0) }
    var invite by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (first) "Entrar na classificação" else "Alcunha e turma") },
        text = {
            Column {
                if (first) OutlinedTextField(invite, { invite = it.take(20).uppercase() }, label = { Text("Código de convite") }, singleLine = true,
                    supportingText = { Text("Quem te passou a app deu-te este código.") })
                OutlinedTextField(nickname, { nickname = it.take(20) }, label = { Text("Alcunha") }, singleLine = true,
                    supportingText = { Text("É o que os outros veem. Não uses o teu nome completo.") })
                OutlinedTextField(group, { group = it.take(12).uppercase() }, label = { Text("Código da turma (opcional)") }, singleLine = true,
                    supportingText = { Text("Combinem o mesmo código na turma, ex.: 11B-MT") })
                if (first) Text(
                    "O que é enviado: a alcunha, a turma, os pontos e as medições das tuas viagens de autocarro (linha, paragens onde " +
                        "entras e sais, horas a que o autocarro passou em cada paragem e a lotação que indicares). Serve para prever " +
                        "melhor os horários e para mostrar à Câmara como funcionam os TUT.\n" +
                        "Para saber se o autocarro vem atrasado, a app pergunta ao servidor pela linha e pela paragem (não fica " +
                        "registado quem perguntou).\n" +
                        "Não é enviado o teu nome, contactos nem por onde andas a pé. Podes apagar a conta quando quiseres.",
                    style = MaterialTheme.typography.bodySmall, color = Neon.Muted, modifier = Modifier.padding(top = 8.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true; error = null
                vm.joinOnline(nickname, group, invite) { err -> busy = false; if (err == null) onClose() else error = err }
            }) { Text(if (first) "Aceito e entro" else "Guardar") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Agora não") } },
    )
}

/** Depois de entrar no autocarro: "Como vai o autocarro?" (uma resposta por viagem). */
@Composable
fun OccupancyAsk(m: ActiveMission, vm: TutViewModel) {
    if (m.boardedAt == null || m.occupancy != null) return
    Column(Modifier.padding(top = 6.dp)) {
        Text("Como vai o autocarro? (+${Game.XP_OCCUPANCY} XP)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("🟢" to "Quase vazio", "🟡" to "Há lugares", "🟠" to "Só em pé", "🔴" to "Cheio").forEachIndexed { i, (icon, label) ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Neon.SurfaceHigh)
                        .clickable { vm.reportOccupancy(i + 1) }.padding(vertical = 8.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(icon, fontSize = 20.sp)
                    Text(label, fontSize = 11.sp, maxLines = 1, color = Neon.Text)
                }
            }
        }
    }
}
