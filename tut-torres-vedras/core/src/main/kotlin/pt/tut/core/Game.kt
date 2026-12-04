package pt.tut.core

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.IsoFields
import kotlin.random.Random

/*
 * "Modo Rota": cada viagem é uma missão. Ganha XP por apanhar o autocarro a tempo
 * (confirmado pelo GPS perto da paragem), sobe de nível, desbloqueia conquistas,
 * mantém séries de dias seguidos e cumpre desafios semanais.
 */

@Serializable
data class Profile(
    val name: String = "",
    val birthDate: String? = null, // yyyy-MM-dd, só guardado no telemóvel
    val onboarded: Boolean = false,
) {
    fun birthday(): LocalDate? = birthDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun isBirthday(today: LocalDate) = birthday()?.let { it.month == today.month && it.dayOfMonth == today.dayOfMonth } == true
    fun age(today: LocalDate) = birthday()?.let { java.time.Period.between(it, today).years }
}

@Serializable
data class ActiveMission(
    val destName: String,
    val boardingStopId: String,
    val alightingStopId: String,
    val departure: Int,
    val arrival: Int,
    val deadline: Int? = null,
    val lineIds: List<String>,
    val stopIds: List<String>,
    val transfers: Int,
    val epochDay: Long,
    val checkedIn: Boolean = false,
)

@Serializable
data class CompletedMission(
    val epochDay: Long,
    val dayOfWeek: Int,
    val departure: Int,
    val lineIds: List<String>,
    val stopIds: List<String>,
    val transfers: Int,
    val onTime: Boolean,
    val verified: Boolean,
    val xp: Int,
)

@Serializable
data class GameState(
    val xp: Int = 0,
    val missions: List<CompletedMission> = emptyList(),
    val visitedStops: Set<String> = emptySet(),
    val linesRidden: Set<String> = emptySet(),
    val achievements: Map<String, Long> = emptyMap(), // id -> dia desbloqueado
    val claimedChallenges: Set<String> = emptySet(),  // "semana:id"
    val active: ActiveMission? = null,
    val birthdayShownYear: Int? = null,
)

data class LevelInfo(val level: Int, val title: String, val xpInLevel: Int, val xpForNext: Int) {
    val progress get() = xpInLevel.toFloat() / xpForNext
}

data class Achievement(val id: String, val title: String, val description: String, val icon: String)

data class Challenge(val id: String, val title: String, val target: Int, val xp: Int, val progress: Int) {
    val done get() = progress >= target
}

data class XpLine(val label: String, val xp: Int)

data class MissionOutcome(
    val state: GameState,
    val xpGained: Int,
    val breakdown: List<XpLine>,
    val newAchievements: List<Achievement>,
    val completedChallenges: List<Challenge>,
    val levelUp: LevelInfo?,
    val verified: Boolean,
)

sealed interface CheckResult {
    data class Ok(val state: GameState, val xp: Int, val message: String) : CheckResult
    data class TooFar(val meters: Int) : CheckResult
    data class Late(val message: String) : CheckResult
    data object NoMission : CheckResult
}

object Game {
    val TITLES = listOf(
        "Novato", "Passageiro", "Explorador", "Navegador", "Veterano das Rotas",
        "Mestre das Linhas", "Rei do Terminal", "Lenda de Torres Vedras",
    )

    /** XP necessário para passar do nível n ao n+1: 150, 250, 350, … */
    fun xpForLevel(n: Int) = 50 + 100 * n

    fun level(xp: Int): LevelInfo {
        var lvl = 1; var rest = xp
        while (rest >= xpForLevel(lvl)) { rest -= xpForLevel(lvl); lvl++ }
        val title = TITLES[((lvl - 1) / 2).coerceAtMost(TITLES.lastIndex)]
        return LevelInfo(lvl, title, rest, xpForLevel(lvl))
    }

    // ---------- Missões ----------

    fun startMission(state: GameState, j: Journey, destName: String, deadline: Int?, today: LocalDate): GameState =
        state.copy(active = ActiveMission(
            destName = destName,
            boardingStopId = j.boardingStopId, alightingStopId = j.alightingStopId,
            departure = j.departure, arrival = j.arrival, deadline = deadline,
            lineIds = j.legs.map { it.trip.lineId }.distinct(),
            stopIds = j.legs.flatMap { listOf(it.fromStopId, it.toStopId) }.distinct(),
            transfers = j.transfers, epochDay = today.toEpochDay(),
        ))

    fun cancelMission(state: GameState) = state.copy(active = null)

    /** A missão caducou (mais de 90 min depois da chegada prevista, ou noutro dia). */
    fun isExpired(m: ActiveMission, today: LocalDate, now: Int) =
        m.epochDay != today.toEpochDay() || now > m.arrival + 90

    /** Tolerância em metros (maior quando a posição da paragem é aproximada). */
    fun tolerance(stop: Stop?) = if (stop?.approx == true) 600.0 else 200.0

    /** "Estou na paragem": tem de estar perto da paragem antes da hora de partida. */
    fun checkIn(state: GameState, data: TransitData, now: Int, lat: Double?, lon: Double?): CheckResult {
        val m = state.active ?: return CheckResult.NoMission
        if (m.checkedIn) return CheckResult.Ok(state, 0, "Já fez check-in.")
        if (now > m.departure + 1) return CheckResult.Late("O autocarro das ${formatTime(m.departure)} já passou. Ainda pode concluir a missão quando chegar.")
        val stop = data.stops[m.boardingStopId]
        if (lat == null || lon == null || stop == null) return CheckResult.TooFar(-1)
        val d = Geo.distanceMeters(lat, lon, stop.lat, stop.lon)
        if (d > tolerance(stop)) return CheckResult.TooFar(d.toInt())
        val early = m.departure - now
        val xp = 25 + if (early >= 2) 10 else 0
        return CheckResult.Ok(
            state.copy(xp = state.xp + xp, active = m.copy(checkedIn = true)), xp,
            if (early >= 2) "Na paragem com $early min de avanço! +$xp XP" else "Mesmo a tempo! +$xp XP",
        )
    }

    /**
     * "Cheguei": conclui a missão. Se o GPS confirmar que está perto do destino conta como verificada;
     * sem confirmação ganha só metade do XP base.
     */
    fun complete(
        state: GameState, data: TransitData, today: LocalDate, now: Int,
        lat: Double?, lon: Double?, birthday: Boolean,
    ): MissionOutcome? {
        val m = state.active ?: return null
        val stop = data.stops[m.alightingStopId]
        val verified = lat != null && lon != null && stop != null &&
            Geo.distanceMeters(lat, lon, stop.lat, stop.lon) <= tolerance(stop) && now >= m.departure
        val lines = mutableListOf<XpLine>()
        if (verified) lines += XpLine("Missão cumprida", 50) else lines += XpLine("Missão (sem confirmação GPS)", 25)
        if (verified && m.checkedIn) lines += XpLine("Apanhou o autocarro a horas", 15)
        if (verified && m.deadline != null && now <= m.deadline) lines += XpLine("Chegou antes das ${formatTime(m.deadline)}", 20)
        if (verified && m.transfers > 0) lines += XpLine("Mudança de autocarro", 15 * m.transfers)
        val newStops = if (verified) m.stopIds.filter { it !in state.visitedStops } else emptyList()
        if (newStops.isNotEmpty()) lines += XpLine("Paragens novas (${newStops.size})", 20 * newStops.size)
        val newLines = if (verified) m.lineIds.filter { it !in state.linesRidden } else emptyList()
        if (newLines.isNotEmpty()) lines += XpLine("Linha nova", 30 * newLines.size)
        var total = lines.sumOf { it.xp }
        if (birthday) { lines += XpLine("Bónus de aniversário ×2", total); total *= 2 }

        val done = CompletedMission(
            today.toEpochDay(), today.dayOfWeek.value, m.departure, m.lineIds, m.stopIds, m.transfers,
            onTime = verified && m.checkedIn, verified = verified, xp = total,
        )
        var s = state.copy(
            xp = state.xp + total, missions = state.missions + done, active = null,
            visitedStops = state.visitedStops + newStops, linesRidden = state.linesRidden + newLines,
        )
        // Conquistas
        val unlocked = ACHIEVEMENTS.filter { it.id !in s.achievements && achieved(it.id, s, data, today, done, birthday) }
        s = s.copy(achievements = s.achievements + unlocked.associate { it.id to today.toEpochDay() })
        // Desafios semanais
        val week = weekKey(today)
        val ch = weeklyChallenges(s, data, today).filter { it.done && "$week:${it.id}" !in s.claimedChallenges }
        if (ch.isNotEmpty()) {
            val chXp = ch.sumOf { it.xp }
            lines += XpLine("Desafios semanais (${ch.size})", chXp)
            total += chXp
            s = s.copy(xp = s.xp + chXp, claimedChallenges = s.claimedChallenges + ch.map { "$week:${it.id}" })
        }
        val before = level(state.xp); val after = level(s.xp)
        return MissionOutcome(s, total, lines, unlocked, ch, if (after.level > before.level) after else null, verified)
    }

    // ---------- Séries ----------

    /** Dias úteis seguidos com pelo menos uma missão (o fim de semana não quebra a série). */
    fun streak(state: GameState, today: LocalDate): Int {
        val days = state.missions.map { it.epochDay }.toSet()
        var d = today
        if (d.toEpochDay() !in days) d = d.minusDays(1) // hoje ainda pode fazer
        var count = 0
        while (true) {
            if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) {
                if (d.toEpochDay() in days) count++
                d = d.minusDays(1); continue
            }
            if (d.toEpochDay() !in days) break
            count++; d = d.minusDays(1)
            if (count > 3650) break
        }
        return count
    }

    // ---------- Conquistas ----------

    val ACHIEVEMENTS = listOf(
        Achievement("first", "Primeira missão", "Concluir a primeira missão", "🚌"),
        Achievement("m10", "Habitué", "10 missões concluídas", "🎯"),
        Achievement("m50", "Profissional", "50 missões concluídas", "🏆"),
        Achievement("m100", "Centenário", "100 missões concluídas", "💯"),
        Achievement("streak5", "Em série", "5 dias úteis seguidos", "🔥"),
        Achievement("streak20", "Imparável", "20 dias úteis seguidos", "⚡"),
        Achievement("ontime10", "Pontual", "Apanhar o autocarro a horas 10 vezes", "⏱️"),
        Achievement("transfer", "Baldeação", "Primeira viagem com mudança", "🔀"),
        Achievement("alllines", "Colecionador", "Andar em todas as linhas", "🌈"),
        Achievement("stops10", "Explorador", "Visitar 10 paragens diferentes", "🧭"),
        Achievement("allstops", "Cidade conquistada", "Visitar todas as paragens", "👑"),
        Achievement("early", "Madrugador", "Missão com partida antes das 7:30", "🌅"),
        Achievement("night", "Noctívago", "Missão com partida depois das 20:00", "🌙"),
        Achievement("weekend", "Fim de semana", "Missão ao sábado ou domingo", "🎉"),
        Achievement("birthday", "Aniversariante", "Missão no dia de anos", "🎂"),
    )

    private fun achieved(id: String, s: GameState, data: TransitData, today: LocalDate, last: CompletedMission, birthday: Boolean): Boolean {
        val verified = s.missions.filter { it.verified }
        return when (id) {
            "first" -> s.missions.isNotEmpty()
            "m10" -> s.missions.size >= 10
            "m50" -> s.missions.size >= 50
            "m100" -> s.missions.size >= 100
            "streak5" -> streak(s, today) >= 5
            "streak20" -> streak(s, today) >= 20
            "ontime10" -> s.missions.count { it.onTime } >= 10
            "transfer" -> verified.any { it.transfers > 0 }
            "alllines" -> data.lines.keys.isNotEmpty() && s.linesRidden.containsAll(data.lines.keys)
            "stops10" -> s.visitedStops.size >= 10
            "allstops" -> s.visitedStops.containsAll(data.stops.keys)
            "early" -> last.verified && last.departure < 7 * 60 + 30
            "night" -> last.verified && last.departure >= 20 * 60
            "weekend" -> last.verified && last.dayOfWeek >= 6
            "birthday" -> birthday
            else -> false
        }
    }

    // ---------- Desafios semanais ----------

    fun weekKey(d: LocalDate) = "${d.get(IsoFields.WEEK_BASED_YEAR)}-W${d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"

    /** 3 desafios por semana, sempre os mesmos durante a semana (escolhidos a partir do número da semana). */
    fun weeklyChallenges(s: GameState, data: TransitData, today: LocalDate): List<Challenge> {
        val monday = today.with(DayOfWeek.MONDAY).toEpochDay()
        val week = s.missions.filter { it.epochDay in monday..monday + 6 }
        val verified = week.filter { it.verified }
        val before = s.missions.filter { it.epochDay < monday && it.verified }
        val stopsBefore = before.flatMap { it.stopIds }.toSet()
        val lineList = data.lines.values.sortedBy { it.shortName }
        val rnd = Random(weekKey(today).hashCode())
        val line = lineList.getOrNull(rnd.nextInt(lineList.size.coerceAtLeast(1)))
        val pool = buildList {
            add(Challenge("five", "Concluir 5 missões", 5, 120, week.size))
            add(Challenge("ontime3", "Apanhar o autocarro a horas 3 vezes", 3, 100, week.count { it.onTime }))
            add(Challenge("twolines", "Andar em 2 linhas diferentes", 2, 80, verified.flatMap { it.lineIds }.toSet().size))
            add(Challenge("newstop", "Visitar uma paragem nova", 1, 80, verified.flatMap { it.stopIds }.count { it !in stopsBefore }.coerceAtMost(1)))
            add(Challenge("transfer", "Fazer uma viagem com mudança", 1, 90, verified.count { it.transfers > 0 }.coerceAtMost(1)))
            add(Challenge("early", "Uma missão antes das 8:00", 1, 70, verified.count { it.departure < 8 * 60 }.coerceAtMost(1)))
            if (line != null) add(Challenge("line-${line.id}", "Apanhar a ${line.name}", 1, 90,
                verified.count { line.id in it.lineIds }.coerceAtMost(1)))
            add(Challenge("three-days", "Missões em 3 dias diferentes", 3, 100, week.map { it.epochDay }.toSet().size))
        }
        return pool.shuffled(rnd).take(3).map { it.copy(progress = it.progress.coerceAtMost(it.target)) }
    }
}
