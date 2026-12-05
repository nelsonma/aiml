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
    /** Primeira e última viagem (para os registos de horário). */
    val firstTripId: String = "",
    val firstLineId: String = "",
    val lastTripId: String = "",
    val lastLineId: String = "",
    /** "Entrei no autocarro": hora real e se o GPS confirmou. */
    val boardedAt: Int? = null,
    val boardGps: Boolean = false,
    /** Deteção automática (ver [RideDetector]). */
    val ride: RideTrack = RideTrack(),
    /** Identificador desta viagem (liga os registos entre si sem identificar a pessoa). */
    val rideId: String = "",
    /** Índices, na primeira viagem, da paragem de entrada e da última paragem desse troço. */
    val legFromIdx: Int = -1,
    val legToIdx: Int = -1,
    /** Passagens medidas em cada paragem do troço (posição relativa à paragem de entrada). */
    val passes: List<PassMark> = emptyList(),
    /** Lotação indicada pelo passageiro (1 vazio … 4 cheio). */
    val occupancy: Int? = null,
)

/** Chegada/partida medidas numa paragem do troço ([k] = 0 é a paragem de entrada). Segundos desde a meia-noite. */
@Serializable
data class PassMark(val k: Int, val arrSec: Int? = null, val depSec: Int? = null)

/** Passagem real do autocarro numa paragem (para a base de tempos entre paragens). */
@Serializable
data class StopPass(
    val rideId: String, val epochDay: Long, val lineId: String, val tripId: String, val stopId: String,
    /** Posição da paragem na viagem. */
    val seq: Int,
    /** Hora do horário (minutos). */
    val scheduled: Int,
    val arrSec: Int? = null, val depSec: Int? = null,
    val accuracyM: Int? = null,
    val uploaded: Boolean = false,
)

/** Lotação do autocarro indicada por quem viaja. */
@Serializable
data class OccupancyReport(
    val rideId: String, val epochDay: Long, val lineId: String, val tripId: String, val stopId: String,
    val seq: Int, val level: Int, val atMin: Int, val uploaded: Boolean = false,
)

/** Estado da deteção automática de entrada/saída do autocarro (guardado entre posições GPS). */
@Serializable
data class RideTrack(
    /** Última vez (epoch s) em que o GPS o viu dentro da zona da paragem de embarque. */
    val atStopLastSec: Long? = null,
    /** Posições seguidas a velocidade de autocarro. */
    val fastFixes: Int = 0,
    /** Entrou na zona da paragem de destino (epoch s e hora). */
    val destEnterSec: Long? = null,
    val destEnterMin: Int? = null,
    /** Desde quando está parado/a andar a pé na zona de destino. */
    val slowSinceSec: Long? = null,
    /** Progresso (metros) ao longo do percurso do troço e quando foi medido. */
    val prog: Double? = null,
    val progSec: Long? = null,
    /** Momento em que saiu da paragem de entrada (passou 20 m além dela). */
    val depCandSec: Long? = null,
    /** Posição anterior, para calcular a velocidade quando o GPS não a dá. */
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val lastSec: Long? = null,
)

/** Registo feito por um passageiro: hora real a que o autocarro passou (ou não passou). */
@Serializable
enum class ReportKind { BOARD, ALIGHT, NO_SHOW }

@Serializable
data class TimeReport(
    val epochDay: Long,
    val kind: ReportKind,
    val lineId: String,
    val tripId: String,
    val stopId: String,
    /** Hora do horário (minutos desde a meia-noite). */
    val scheduled: Int,
    /** Hora real registada (nula em NO_SHOW). */
    val actual: Int?,
    /** O GPS confirmou que estava na paragem. */
    val gps: Boolean,
    val accuracyM: Int? = null,
    val recordedAtEpochSec: Long = 0,
    val rideId: String = "",
    val uploaded: Boolean = false,
) {
    /** Minutos de atraso (negativo = adiantado). */
    val delayMin get() = actual?.let { it - scheduled }
}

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
    /** Registos de horário (os mais recentes; para estatísticas e para partilhar). */
    val reports: List<TimeReport> = emptyList(),
    /** Tempos reais de passagem nas paragens e lotação (para enviar para a base de dados partilhada). */
    val passes: List<StopPass> = emptyList(),
    val occupancy: List<OccupancyReport> = emptyList(),
    /** XP já enviado para a classificação online. */
    val xpSynced: Int = 0,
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

    fun startMission(state: GameState, j: Journey, destName: String, deadline: Int?, today: LocalDate): GameState {
        val first = j.legs.first()
        val sts = first.trip.stopTimes
        val from = sts.indexOfFirst { it.stopId == first.fromStopId && it.time == first.departure }
            .takeIf { it >= 0 } ?: sts.indexOfFirst { it.stopId == first.fromStopId }
        val to = (from + 1 until sts.size).firstOrNull { sts[it].stopId == first.toStopId && sts[it].time == first.arrival }
            ?: (from + 1 until sts.size).firstOrNull { sts[it].stopId == first.toStopId } ?: -1
        return state.copy(active = ActiveMission(
            rideId = java.util.UUID.randomUUID().toString(), legFromIdx = if (to > from) from else -1, legToIdx = if (to > from) to else -1,
            destName = destName,
            boardingStopId = j.boardingStopId, alightingStopId = j.alightingStopId,
            departure = j.departure, arrival = j.arrival, deadline = deadline,
            lineIds = j.legs.map { it.trip.lineId }.distinct(),
            stopIds = j.legs.flatMap { listOf(it.fromStopId, it.toStopId) }.distinct(),
            transfers = j.transfers, epochDay = today.toEpochDay(),
            firstTripId = j.legs.first().trip.id, firstLineId = j.legs.first().trip.lineId,
            lastTripId = j.legs.last().trip.id, lastLineId = j.legs.last().trip.lineId,
        ))
    }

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

    // ---------- Registos de horário ("Entrei" / "Saí" / "Não passou") ----------

    const val XP_BOARD = 15
    const val XP_ALIGHT = 15
    const val XP_VERIFIED_TRIP = 10
    const val XP_NO_SHOW = 10
    /** Margem extra em metros para os registos (o autocarro pode já ter andado um pouco). */
    const val REPORT_EXTRA_M = 150.0
    const val MAX_REPORTS = 1000

    private fun addReport(s: GameState, r: TimeReport) = s.copy(reports = (s.reports + r).takeLast(MAX_REPORTS))

    private fun delayText(delay: Int) = when {
        delay > 1 -> "$delay min de atraso"
        delay < -1 -> "${-delay} min adiantado"
        else -> "a horas"
    }

    /** "Entrei no autocarro": regista a hora real de partida na paragem de embarque. */
    fun board(state: GameState, data: TransitData, now: Int, lat: Double?, lon: Double?, accuracyM: Int?, epochSec: Long): CheckResult {
        val m = state.active ?: return CheckResult.NoMission
        if (m.boardedAt != null) return CheckResult.Ok(state, 0, "A entrada já está registada.")
        if (now < m.departure - 10) return CheckResult.Late("Ainda faltam ${m.departure - now} min para o autocarro das ${formatTime(m.departure)}.")
        if (now > m.departure + 60) return CheckResult.Late("Já passou muito tempo desde a hora do autocarro (${formatTime(m.departure)}).")
        val stop = data.stops[m.boardingStopId]
        if (lat == null || lon == null || stop == null) return CheckResult.TooFar(-1)
        val d = Geo.distanceMeters(lat, lon, stop.lat, stop.lon)
        if (d > tolerance(stop) + REPORT_EXTRA_M) return CheckResult.TooFar(d.toInt())
        val r = TimeReport(m.epochDay, ReportKind.BOARD, m.firstLineId, m.firstTripId, m.boardingStopId, m.departure, now, true, accuracyM, epochSec, rideId = m.rideId)
        val s = addReport(state, r).copy(xp = state.xp + XP_BOARD, active = m.copy(boardedAt = now, boardGps = true, checkedIn = true))
        return CheckResult.Ok(s, XP_BOARD, "Entrada registada: o autocarro passou às ${formatTime(now)}, ${delayText(now - m.departure)}. +$XP_BOARD XP")
    }

    const val XP_OCCUPANCY = 5
    const val MAX_PASSES = 3000

    /** "Como vai o autocarro?": uma resposta por viagem, só depois de a entrada estar detetada. */
    fun reportOccupancy(state: GameState, level: Int): CheckResult {
        val m = state.active ?: return CheckResult.NoMission
        val at = m.boardedAt ?: return CheckResult.Late("Só depois de entrar no autocarro.")
        if (m.occupancy != null) return CheckResult.Ok(state, 0, "Já respondeu nesta viagem.")
        if (level !in 1..4) return CheckResult.Late("Resposta inválida.")
        val r = OccupancyReport(m.rideId, m.epochDay, m.firstLineId, m.firstTripId, m.boardingStopId, m.legFromIdx.coerceAtLeast(0), level, at)
        val s = state.copy(xp = state.xp + XP_OCCUPANCY, occupancy = (state.occupancy + r).takeLast(MAX_REPORTS),
            active = m.copy(occupancy = level))
        return CheckResult.Ok(s, XP_OCCUPANCY, "Obrigado! +$XP_OCCUPANCY XP")
    }

    /** A partir de que hora se pode dizer "o autocarro não passou": 10 min depois da hora (contando o atraso visto em direto). */
    fun noShowFrom(m: ActiveMission, liveDelayMin: Int = 0) = m.departure + liveDelayMin.coerceAtLeast(0) + 10

    /** "O autocarro não passou": só na paragem, 10 min depois da hora. Termina a missão. */
    fun noShow(state: GameState, data: TransitData, now: Int, lat: Double?, lon: Double?, accuracyM: Int?, epochSec: Long,
               liveDelayMin: Int = 0): CheckResult {
        val m = state.active ?: return CheckResult.NoMission
        if (m.boardedAt != null) return CheckResult.Late("Já registou que entrou no autocarro.")
        val from = noShowFrom(m, liveDelayMin)
        if (now < from) return CheckResult.Late("Espere até às ${formatTime(from)}: o autocarro pode vir um pouco atrasado.")
        val stop = data.stops[m.boardingStopId]
        if (lat == null || lon == null || stop == null) return CheckResult.TooFar(-1)
        val d = Geo.distanceMeters(lat, lon, stop.lat, stop.lon)
        if (d > tolerance(stop)) return CheckResult.TooFar(d.toInt())
        val r = TimeReport(m.epochDay, ReportKind.NO_SHOW, m.firstLineId, m.firstTripId, m.boardingStopId, m.departure, null, true, accuracyM, epochSec, rideId = m.rideId)
        val s = addReport(state, r).copy(xp = state.xp + XP_NO_SHOW, active = null)
        return CheckResult.Ok(s, XP_NO_SHOW, "Registado: o autocarro das ${formatTime(m.departure)} não passou até às ${formatTime(now)}. Obrigado! +$XP_NO_SHOW XP")
    }

    /**
     * "Saí do autocarro": regista a hora real de chegada (com GPS na paragem de saída) e conclui a missão.
     * Devolve o resultado da missão com as linhas de XP do registo incluídas.
     */
    fun alight(
        state: GameState, data: TransitData, today: LocalDate, now: Int,
        lat: Double?, lon: Double?, accuracyM: Int?, epochSec: Long, birthday: Boolean,
    ): MissionOutcome? {
        val m = state.active ?: return null
        val stop = data.stops[m.alightingStopId]
        val gps = lat != null && lon != null && stop != null && now >= m.departure &&
            Geo.distanceMeters(lat, lon, stop.lat, stop.lon) <= tolerance(stop) + REPORT_EXTRA_M
        val extra = mutableListOf<XpLine>()
        var s = state
        if (gps) {
            s = addReport(s, TimeReport(m.epochDay, ReportKind.ALIGHT, m.lastLineId, m.lastTripId, m.alightingStopId, m.arrival, now, true, accuracyM, epochSec, rideId = m.rideId))
            extra += XpLine("Registo de chegada (${delayText(now - m.arrival)})", XP_ALIGHT)
            if (m.boardGps) extra += XpLine("Viagem verificada: entrada + saída", XP_VERIFIED_TRIP)
        }
        if (m.boardedAt != null) extra.add(0, XpLine("Registo de entrada (já contado)", 0))
        val out = complete(s, data, today, now, lat, lon, birthday) ?: return null
        val extraXp = extra.sumOf { it.xp }
        return out.copy(
            state = out.state.copy(xp = out.state.xp + extraXp),
            xpGained = out.xpGained + extraXp,
            breakdown = out.breakdown + extra.filter { it.xp > 0 },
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
        if (!verified) {
            // sem GPS no destino não conta: nem pontos, nem missão, nem conquistas
            return MissionOutcome(state.copy(active = null), 0, listOf(XpLine("Missão sem confirmação GPS (sem pontos)", 0)),
                emptyList(), emptyList(), null, false)
        }
        val lines = mutableListOf<XpLine>()
        // sem GPS no destino não há pontos (evita concluir missões sem as ter feito)
        if (verified) lines += XpLine("Missão cumprida", 50) else lines += XpLine("Missão sem confirmação GPS (sem pontos)", 0)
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
        Achievement("reporter10", "Repórter dos horários", "10 registos de horário confirmados pelo GPS", "📋"),
        Achievement("verified5", "Inspetor", "5 viagens verificadas (entrada + saída)", "🔍"),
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
            "reporter10" -> s.reports.count { it.gps } >= 10
            "verified5" -> verifiedTrips(s.reports) >= 5
            else -> false
        }
    }

    /** Viagens com entrada e saída registadas (mesmo dia; conta pares BOARD→ALIGHT). */
    fun verifiedTrips(reports: List<TimeReport>): Int =
        reports.groupBy { it.epochDay }.values.sumOf { day ->
            minOf(day.count { it.kind == ReportKind.BOARD && it.gps }, day.count { it.kind == ReportKind.ALIGHT && it.gps })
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
            add(Challenge("report3", "Registar entrada e saída em 3 viagens", 3, 120,
                verifiedTrips(s.reports.filter { it.epochDay in monday..monday + 6 })))
        }
        return pool.shuffled(rnd).take(3).map { it.copy(progress = it.progress.coerceAtMost(it.target)) }
    }
}

/** Estatísticas dos registos de horário por linha. */
data class LineDelayStats(val lineId: String, val count: Int, val avgDelayMin: Double, val onTimePct: Int, val maxDelayMin: Int, val noShows: Int)

object DelayStats {
    /** "A horas" = entre 1 min adiantado e 3 min de atraso. */
    fun byLine(reports: List<TimeReport>): List<LineDelayStats> =
        reports.filter { it.gps }.groupBy { it.lineId }.map { (line, rs) ->
            val delays = rs.mapNotNull { it.delayMin }
            LineDelayStats(
                lineId = line,
                count = rs.size,
                avgDelayMin = if (delays.isEmpty()) 0.0 else delays.average(),
                onTimePct = if (delays.isEmpty()) 0 else delays.count { it in -1..3 } * 100 / delays.size,
                maxDelayMin = delays.maxOrNull() ?: 0,
                noShows = rs.count { it.kind == ReportKind.NO_SHOW },
            )
        }.sortedBy { it.lineId }

    /** CSV para partilhar (ex.: com os professores ou a Câmara). */
    fun toCsv(reports: List<TimeReport>, data: TransitData?): String = buildString {
        append("data,tipo,linha,viagem,paragem,hora_horario,hora_real,atraso_min,gps,precisao_m\n")
        for (r in reports) {
            val date = java.time.LocalDate.ofEpochDay(r.epochDay)
            val line = data?.lines?.get(r.lineId)?.shortName ?: r.lineId
            val stop = (data?.stops?.get(r.stopId)?.name ?: r.stopId).replace("\"", "'")
            append("$date,${r.kind},$line,${r.tripId},\"$stop\",${formatTime(r.scheduled)},")
            append("${r.actual?.let(::formatTime) ?: ""},${r.delayMin ?: ""},${r.gps},${r.accuracyM ?: ""}\n")
        }
    }
}
