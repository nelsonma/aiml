package pt.tut.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pt.tut.app.TutViewModel
import pt.tut.core.*
import java.time.LocalDate
import kotlin.math.sin
import kotlin.random.Random

/** Permite a qualquer cartão de viagem iniciar uma missão: (viagem, destino, hora limite). */
val LocalStartMission = staticCompositionLocalOf<((Journey, String, Int?) -> Unit)?> { null }

/** Mostrar uma viagem no mapa. */
val LocalShowOnMap = staticCompositionLocalOf<((Journey) -> Unit)?> { null }

internal val GameTitle = TextStyle(fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic)

/** Cabeçalho com gradiente de pôr do sol, nome do jogador e nível. */
@Composable
fun GameHeader(vm: TutViewModel) {
    val game by vm.game.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val lvl = Game.level(game.xp)
    Box(Modifier.fillMaxWidth().background(Neon.Sunset).statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Column {
            Text("TORRES VEDRAS", style = GameTitle.copy(fontSize = 24.sp, letterSpacing = 3.sp), color = Color.White)
            Text(
                "MODO ROTA" + if (profile.name.isNotBlank()) " · ${profile.name.uppercase()}" else "",
                style = GameTitle.copy(fontSize = 12.sp, letterSpacing = 2.sp), color = Color.White.copy(alpha = 0.85f),
            )
        }
        Column(Modifier.align(Alignment.CenterEnd), horizontalAlignment = Alignment.End) {
            Text("NÍVEL ${lvl.level}", style = GameTitle.copy(fontSize = 16.sp), color = Color.White)
            Box(Modifier.width(90.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.3f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(lvl.progress).background(Color.White))
            }
            Text(lvl.title, fontSize = 11.sp, color = Color.White.copy(alpha = 0.9f))
        }
    }
}

/** Ecrã "Missões": perfil, missão ativa, desafios da semana e conquistas. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MissionsScreen(vm: TutViewModel, modifier: Modifier = Modifier) {
    val game by vm.game.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val data by vm.transit.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val d = data ?: return
    val today = now.toLocalDate()
    val nowMin = now.hour * 60 + now.minute
    val lvl = Game.level(game.xp)
    val streak = Game.streak(game, today)
    var editProfile by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        // ---- Cartão do jogador ----
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Neon.SunsetVertical).padding(16.dp)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(56.dp).clip(CircleShape).background(Neon.Night).border(2.dp, Neon.Cyan, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Text(profile.name.take(1).uppercase().ifBlank { "?" }, style = GameTitle.copy(fontSize = 26.sp), color = Neon.Cyan)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(profile.name.ifBlank { "Jogador" }, style = GameTitle.copy(fontSize = 22.sp), color = Color.White)
                        Text("${lvl.title} · Nível ${lvl.level}", color = Color.White.copy(alpha = 0.9f))
                    }
                    TextButton(onClick = { editProfile = true }) { Text("Editar", color = Color.White) }
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { lvl.progress }, modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                    color = Neon.Cyan, trackColor = Color.White.copy(alpha = 0.2f))
                Text("${lvl.xpInLevel} / ${lvl.xpForNext} XP para o nível ${lvl.level + 1}", fontSize = 12.sp, color = Color.White.copy(alpha = 0.85f))
                Spacer(Modifier.height(8.dp))
                Row {
                    Stat("🔥", "$streak", "dias seguidos", Modifier.weight(1f))
                    Stat("🎯", "${game.missions.size}", "missões", Modifier.weight(1f))
                    Stat("🏅", "${game.achievements.size}/${Game.ACHIEVEMENTS.size}", "conquistas", Modifier.weight(1f))
                }
            }
        }

        // ---- Missão ativa ----
        game.active?.let { m ->
            SectionHeader("MISSÃO ATIVA")
            if (Game.isExpired(m, today, nowMin)) {
                Text("A missão para ${m.destName} expirou.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = vm::cancelMission) { Text("Limpar") }
            } else ActiveMissionCard(m, d, nowMin, vm)
        } ?: run {
            SectionHeader("MISSÃO")
            Text("Escolha uma viagem (no mapa, toque no destino) e toque em ▶ Começar missão. " +
                "Comece uma missão e viaje: o GPS deteta quando entra e sai do autocarro, dá XP e ajuda a medir os atrasos.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        LeaderboardCard(vm, profile.name)
        ReportsCard(vm, d, game.reports)

        // ---- Desafios da semana ----
        SectionHeader("DESAFIOS DA SEMANA")
        val week = Game.weekKey(today)
        Game.weeklyChallenges(game, d, today).forEach { c ->
            val claimed = "$week:${c.id}" in game.claimedChallenges
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (claimed) "✅" else "⭐", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.title, fontWeight = FontWeight.SemiBold)
                        LinearProgressIndicator(progress = { c.progress.toFloat() / c.target },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = if (claimed) Neon.Gold else Neon.Pink)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("${c.progress}/${c.target}\n+${c.xp} XP", textAlign = TextAlign.End, fontSize = 12.sp, color = Neon.Gold)
                }
            }
        }

        // ---- Conquistas ----
        SectionHeader("CONQUISTAS")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Game.ACHIEVEMENTS.forEach { a ->
                val got = a.id in game.achievements
                Column(
                    Modifier.width(100.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (got) Neon.SurfaceHigh else Neon.Surface)
                        .border(1.dp, if (got) Neon.Gold else Color.Transparent, RoundedCornerShape(14.dp))
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(if (got) a.icon else "🔒", fontSize = 26.sp)
                    Text(a.title, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        color = if (got) Neon.Text else Neon.Muted)
                    Text(a.description, fontSize = 10.sp, textAlign = TextAlign.Center, color = Neon.Muted, lineHeight = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (editProfile) ProfileDialog(profile, onSave = { vm.saveProfile(it); editProfile = false }, onDismiss = { editProfile = false })
}

@Composable
private fun Stat(icon: String, value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$icon $value", style = GameTitle.copy(fontSize = 18.sp), color = Color.White)
        Text(label, fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f))
    }
}

@Composable
private fun SectionHeader(t: String) {
    Text(t, style = GameTitle.copy(fontSize = 16.sp, letterSpacing = 2.sp), color = Neon.Pink,
        modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
}

@Composable
fun ActiveMissionCard(m: ActiveMission, d: TransitData, nowMin: Int, vm: TutViewModel) {
    val board = d.stops[m.boardingStopId]?.name ?: m.boardingStopId
    val dest = d.stops[m.alightingStopId]?.name ?: m.alightingStopId
    val live by vm.live.collectAsStateWithLifecycle()
    Card(
        Modifier.fillMaxWidth().border(2.dp, Neon.Sunset, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("▶ ${m.destName.uppercase()}", style = GameTitle.copy(fontSize = 20.sp), color = Neon.Cyan)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                m.lineIds.forEach { LineBadge(d.lines[it], Modifier.padding(end = 6.dp)) }
                Text("${formatTime(m.departure)} $board → ${formatTime(m.arrival)} $dest", style = MaterialTheme.typography.bodyMedium)
            }
            val wait = m.departure - nowMin
            Spacer(Modifier.height(8.dp))
            Step(done = m.checkedIn, text =
                if (m.checkedIn) "Na paragem $board"
                else if (wait >= 0) "1. Esteja em $board — faltam $wait min" else "1. Hora do autocarro: ${formatTime(m.departure)}")
            Step(done = m.boardedAt != null, text =
                m.boardedAt?.let { "Entrou às ${formatTime(it)}" + delayLabel(it - m.departure) }
                    ?: "2. Entre no autocarro — o GPS deteta sozinho (+${Game.XP_BOARD} XP)")
            Step(done = false, text = "3. Saia em $dest — conta sozinho (+${Game.XP_ALIGHT} XP" +
                (if (m.boardedAt != null) ", +${Game.XP_VERIFIED_TRIP} viagem verificada)" else ")"))
            Text("Sem botões: a app usa a zona da paragem e a velocidade para saber quando entra e sai. " +
                "Só conta se o GPS o vir na paragem, no autocarro e no destino.",
                style = MaterialTheme.typography.bodySmall, color = Neon.Muted, modifier = Modifier.padding(top = 4.dp))
            missionLiveLabel(m, live)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Neon.Gold, fontWeight = FontWeight.Bold) }
            if (m.boardedAt == null) vm.usualDelayText(m.firstLineId, m.boardingStopId, m.departure).takeIf { it.isNotEmpty() }?.let {
                Text("📊 Nesta paragem, a esta hora, o autocarro $it.", style = MaterialTheme.typography.bodySmall, color = Neon.Gold)
            }
            OccupancyAsk(m, vm)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(missionStatus(d, m), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::cancelMission) { Text("Desistir") }
            }
            if (m.boardedAt == null && m.checkedIn && nowMin >= Game.noShowFrom(m, live[m.firstTripId]?.delayMin ?: 0)) {
                OutlinedButton(onClick = vm::reportNoShow, modifier = Modifier.padding(top = 4.dp)) {
                    Text("⚠️ O autocarro não passou (+${Game.XP_NO_SHOW} XP)")
                }
            }
        }
    }
}

/** Tempo real na missão: antes de entrar, a que horas passa; depois, a que horas chega (nulo se não houver previsão em direto). */
internal fun missionLiveLabel(m: ActiveMission, live: LiveDelays): String? =
    if (m.boardedAt == null) liveLabel(live[m.firstTripId], m.departure) else liveLabel(live[m.lastTripId], m.arrival, "chega às")

/** Estado atual da missão, em palavras. */
internal fun missionStatus(d: TransitData, m: ActiveMission): String = when {
    m.boardedAt != null && m.ride.destEnterSec != null -> "📍 Em ${d.stops[m.alightingStopId]?.name}: ao sair do autocarro a missão fica concluída."
    m.boardedAt != null -> "🚌 No autocarro, a caminho de ${d.stops[m.alightingStopId]?.name}."
    m.checkedIn -> "🚏 Na paragem, à espera do autocarro."
    else -> "🚶 A caminho de ${d.stops[m.boardingStopId]?.name}."
}

private fun delayLabel(d: Int) = when {
    d > 1 -> " · $d min de atraso"
    d < -1 -> " · ${-d} min adiantado"
    else -> " · a horas"
}

/** Os meus registos de horário: atraso médio por linha e partilha em CSV. */
@Composable
fun ReportsCard(vm: TutViewModel, d: TransitData, reports: List<TimeReport>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text("📋 REGISTOS DE HORÁRIO", style = GameTitle.copy(fontSize = 16.sp), color = Neon.Cyan)
            val gps = reports.count { it.gps }
            Text("$gps registos confirmados · ${Game.verifiedTrips(reports)} viagens verificadas", style = MaterialTheme.typography.bodyMedium)
            if (reports.isEmpty()) Text("Nas missões, a app regista sozinha a hora real a que entra e sai do autocarro.",
                style = MaterialTheme.typography.bodySmall, color = Neon.Muted)
            DelayStats.byLine(reports).forEach { st ->
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    LineBadge(d.lines[st.lineId], Modifier.padding(end = 8.dp))
                    Text("atraso médio ${"%.1f".format(st.avgDelayMin)} min · ${st.onTimePct}% a horas" +
                        (if (st.noShows > 0) " · ${st.noShows} não passou" else "") + " · ${st.count} reg.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (reports.isNotEmpty()) TextButton(onClick = { vm.shareReports(ctx) }) { Text("Partilhar registos (CSV)") }
        }
    }
}

@Composable
private fun Step(done: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(if (done) "✅" else "⬜", fontSize = 14.sp)
        Text("  $text", style = MaterialTheme.typography.bodyMedium)
    }
}

/** Primeira utilização / editar perfil: nome e data de nascimento (opcional). Fica só no telemóvel. */
@Composable
fun ProfileDialog(initial: Profile, onSave: (Profile) -> Unit, onDismiss: (() -> Unit)?) {
    var name by remember { mutableStateOf(initial.name) }
    var day by remember { mutableStateOf(initial.birthday()?.dayOfMonth?.toString() ?: "") }
    var month by remember { mutableStateOf(initial.birthday()?.monthValue?.toString() ?: "") }
    var year by remember { mutableStateOf(initial.birthday()?.year?.toString() ?: "") }
    val birth = runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
    AlertDialog(
        onDismissRequest = { onDismiss?.invoke() },
        title = { Text(if (initial.onboarded) "Perfil" else "Bem-vindo ao Modo Rota!") },
        text = {
            Column {
                if (!initial.onboarded) Text("Cada viagem de autocarro é uma missão. Ganhe XP, suba de nível e desbloqueie conquistas.",
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it.take(20) }, label = { Text("Como te chamas?") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Text("Data de nascimento (opcional)", style = MaterialTheme.typography.labelLarge)
                Row {
                    OutlinedTextField(day, { day = it.filter(Char::isDigit).take(2) }, label = { Text("Dia") }, singleLine = true, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(month, { month = it.filter(Char::isDigit).take(2) }, label = { Text("Mês") }, singleLine = true, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("Ano") }, singleLine = true, modifier = Modifier.weight(1.3f))
                }
                Text("Fica guardado só neste telemóvel.", style = MaterialTheme.typography.bodySmall, color = Neon.Muted)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onSave(Profile(name.trim(), birth?.toString(), true)) }) { Text("Vamos!") }
        },
        dismissButton = { if (onDismiss != null) TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Ecrã "MISSÃO CUMPRIDA" com o XP ganho. */
@Composable
fun MissionCompleteDialog(out: MissionOutcome, onDismiss: () -> Unit) {
    val scale = remember { Animatable(0.3f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 200f)) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
            if (out.newAchievements.isNotEmpty() || out.levelUp != null) Confetti(Modifier.fillMaxSize())
            Column(Modifier.padding(24.dp).scale(scale.value), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (out.verified) "MISSÃO\nCUMPRIDA" else "MISSÃO\nCONCLUÍDA",
                    style = GameTitle.copy(fontSize = 46.sp, lineHeight = 46.sp, letterSpacing = 2.sp,
                        brush = Brush.verticalGradient(listOf(Neon.Gold, Neon.Orange, Neon.Pink))),
                    textAlign = TextAlign.Center, modifier = Modifier.rotate(-4f),
                )
                Spacer(Modifier.height(12.dp))
                Text("+${out.xpGained} XP", style = GameTitle.copy(fontSize = 34.sp), color = Neon.Cyan)
                Spacer(Modifier.height(8.dp))
                out.breakdown.forEach { Text("${it.label}  +${it.xp}", color = Neon.Text, fontSize = 14.sp) }
                out.levelUp?.let {
                    Spacer(Modifier.height(14.dp))
                    Text("SUBIU DE NÍVEL!", style = GameTitle.copy(fontSize = 24.sp), color = Neon.Gold)
                    Text("Nível ${it.level} · ${it.title}", color = Neon.Text, fontWeight = FontWeight.Bold)
                }
                out.newAchievements.forEach {
                    Spacer(Modifier.height(10.dp))
                    Text("${it.icon}  ${it.title}", style = GameTitle.copy(fontSize = 20.sp), color = Neon.Pink)
                    Text(it.description, color = Neon.Muted, fontSize = 13.sp)
                }
                if (!out.verified) {
                    Spacer(Modifier.height(10.dp))
                    Text("Dica: com o GPS ligado e perto do destino ganha XP completo.", color = Neon.Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(18.dp))
                Text("toque para continuar", color = Neon.Muted, fontSize = 12.sp)
            }
        }
    }
}

/** Surpresa de aniversário. */
@Composable
fun BirthdayDialog(profile: Profile, today: LocalDate, onDismiss: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val s by pulse.animateFloat(0.95f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "s")
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Neon.SunsetVertical).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
            Confetti(Modifier.fillMaxSize())
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text("🎂", fontSize = 72.sp, modifier = Modifier.scale(s))
                Text("PARABÉNS,", style = GameTitle.copy(fontSize = 36.sp), color = Color.White)
                Text(profile.name.uppercase() + "!", style = GameTitle.copy(fontSize = 48.sp,
                    brush = Brush.horizontalGradient(listOf(Neon.Gold, Neon.Cyan))), textAlign = TextAlign.Center)
                profile.age(today)?.let {
                    Text("$it ANOS", style = GameTitle.copy(fontSize = 30.sp, letterSpacing = 4.sp), color = Neon.Gold)
                }
                Spacer(Modifier.height(16.dp))
                Text("Hoje todas as missões valem XP a dobrar.\nE há uma conquista especial à tua espera 🎁",
                    color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(24.dp))
                Text("toca para continuar", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
            }
        }
    }
}

/** Confettis simples desenhados em Canvas. */
@Composable
fun Confetti(modifier: Modifier = Modifier) {
    val pieces = remember {
        val r = Random(7)
        List(90) { floatArrayOf(r.nextFloat(), r.nextFloat(), 0.5f + r.nextFloat(), r.nextFloat() * 6.28f, r.nextInt(5).toFloat()) }
    }
    val colors = listOf(Neon.Pink, Neon.Cyan, Neon.Gold, Neon.Orange, Neon.Purple)
    val t by rememberInfiniteTransition(label = "confetti")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "t")
    Canvas(modifier) {
        pieces.forEach { p ->
            val y = ((p[1] + t * p[2]) % 1f) * size.height
            val x = p[0] * size.width + sin(t * 12f + p[3]) * 18f
            drawRect(colors[p[4].toInt()], topLeft = Offset(x, y), size = Size(14f, 8f))
        }
    }
}
