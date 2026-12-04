package pt.tut.core

import java.time.LocalDate
import kotlin.math.roundToInt

/** Uma posição GPS. [speedMps] é a velocidade dada pelo GPS (nula se não a der). */
data class Fix(
    val lat: Double, val lon: Double,
    val accuracyM: Float?, val speedMps: Float?,
    val epochSec: Long,
    /** Minutos desde a meia-noite (hora local) no momento da posição. */
    val nowMin: Int,
) {
    /** Segundos desde a meia-noite (hora local) de um instante [t] próximo desta posição. */
    fun secOfDay(t: Long): Int = nowMin * 60 + (epochSec % 60).toInt() - (epochSec - t).toInt()
}

/** O que aconteceu com esta posição. */
sealed interface RideEvent {
    data class AtStop(val message: String) : RideEvent
    data class Boarded(val message: String) : RideEvent
    data class Arrived(val outcome: MissionOutcome) : RideEvent
}

data class RideUpdate(val state: GameState, val event: RideEvent?)

/** Percurso de um troço (da paragem de entrada à última) com a distância acumulada e a posição de cada paragem. */
class LegTrack(val points: List<Pair<Double, Double>>, val stopIds: List<String>, val stopProg: DoubleArray) {
    val cum = DoubleArray(points.size).also { c ->
        for (i in 1 until points.size) c[i] = c[i - 1] + Geo.distanceMeters(points[i - 1].first, points[i - 1].second, points[i].first, points[i].second)
    }
    val length get() = cum.last()

    /**
     * Metros percorridos ao longo do troço para a posição dada, procurando só à frente de [from]
     * (as linhas passam duas vezes nas mesmas ruas). Nulo se estiver a mais de [maxOff] metros do percurso.
     */
    fun project(lat: Double, lon: Double, from: Double, maxOff: Double, back: Double = 80.0, ahead: Double = 2500.0): Double? {
        var best = Double.MAX_VALUE; var bestProg = 0.0
        for (i in 0 until points.size - 1) {
            if (cum[i + 1] < from - back || cum[i] > from + ahead) continue
            val a = points[i]; val b = points[i + 1]
            val k = Math.cos(Math.toRadians(lat)) * 111_320.0
            val ax = a.second * k; val ay = a.first * 111_320.0; val bx = b.second * k; val by = b.first * 111_320.0
            val px = lon * k; val py = lat * 111_320.0
            val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
            val t = if (l2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0.0, 1.0)
            val d = Math.hypot(px - ax - t * dx, py - ay - t * dy)
            if (d < best) { best = d; bestProg = cum[i] + t * (cum[i + 1] - cum[i]) }
        }
        return bestProg.takeIf { best <= maxOff }
    }

    companion object {
        /** Troço da viagem [trip] entre as paragens de índice [from] e [to]. */
        fun of(data: TransitData, trip: Trip, from: Int, to: Int): LegTrack? {
            if (from < 0 || to <= from || to >= trip.stopTimes.size) return null
            val ids = trip.stopTimes.subList(from, to + 1).map { it.stopId }
            val stops = ids.map { data.stops[it] ?: return null }
            val shape = data.shapes[trip.patternId]
            if (shape != null && shape.stopShapeIdx.size == trip.stopTimes.size) {
                val idx = shape.stopShapeIdx.subList(from, to + 1)
                val ok = idx.all { it in shape.points.indices } && idx.zipWithNext().all { (a, b) -> b >= a } && idx.last() > idx.first()
                if (ok) {
                    val pts = shape.points.subList(idx.first(), idx.last() + 1)
                    val t = LegTrack(pts, ids, DoubleArray(ids.size))
                    for (k in ids.indices) t.stopProg[k] = t.cum[idx[k] - idx.first()]
                    return t
                }
            }
            val pts = stops.map { it.lat to it.lon }
            val t = LegTrack(pts, ids, DoubleArray(ids.size))
            for (k in ids.indices) t.stopProg[k] = t.cum[k]
            return t
        }
    }
}

/**
 * Deteção automática de entrada e saída do autocarro, sem botões:
 *
 *  - **Na paragem:** o GPS põe-no dentro da zona (geofence) da paragem de embarque → check-in.
 *  - **Entrou:** esteve na paragem há pouco (≤ 5 min) e passa a deslocar-se a velocidade de autocarro (≥ 18 km/h)
 *    em 2 posições seguidas, perto do percurso da linha, à volta da hora do autocarro. A hora real de partida é
 *    o momento em que se afastou 20 m da paragem (ou a última vez que foi visto nela).
 *  - **Saiu:** depois de entrar, chega à zona da paragem de destino e fica parado/a andar a pé (≤ 9 km/h) pelo menos
 *    40 s, ou afasta-se dela a pé. A hora real de chegada é quando entrou na zona. Se o autocarro passar pela
 *    paragem sem parar (continuou dentro), não conta.
 *
 * Durante a viagem mede também a que horas o autocarro chega e parte de **cada paragem** do percurso
 * (projetando o GPS no traçado da linha e interpolando entre posições): é a base de tempos reais entre paragens.
 *
 * Só depois de sair é que a missão fica concluída e dá pontos.
 */
object RideDetector {
    /** Raio da zona das paragens (mais a imprecisão do GPS, até [MAX_ACC_BONUS_M]). */
    const val STOP_RADIUS_M = 60.0
    const val MAX_ACC_BONUS_M = 50.0
    /** Posições com imprecisão maior do que isto são ignoradas. */
    const val MAX_ACCURACY_M = 80f
    /** Velocidade de autocarro / a pé (m/s). */
    const val BUS_SPEED_MPS = 5.0
    const val WALK_SPEED_MPS = 2.5
    const val FAST_FIXES_TO_BOARD = 2
    const val AT_STOP_RECENT_SEC = 300
    const val SLOW_TO_ALIGHT_SEC = 40
    /** Distância máxima ao percurso da linha para contar como "no autocarro". */
    const val ROUTE_MAX_M = 70.0
    /** A chegada/partida de uma paragem mede-se ao cruzar a linha [STOP_LINE_M] antes/depois dela. */
    const val STOP_LINE_M = 20.0

    fun radius(stop: Stop, acc: Float?) =
        (if (stop.approx) Game.tolerance(stop) else STOP_RADIUS_M) + minOf((acc ?: 20f).toDouble(), MAX_ACC_BONUS_M)

    @Volatile private var trackCache: Pair<String, LegTrack?>? = null

    private fun track(data: TransitData, m: ActiveMission): LegTrack? {
        val key = "${m.firstTripId}:${m.legFromIdx}:${m.legToIdx}"
        trackCache?.let { if (it.first == key) return it.second }
        val trip = data.trips.firstOrNull { it.id == m.firstTripId }
        val t = trip?.let { LegTrack.of(data, it, m.legFromIdx, m.legToIdx) }
        trackCache = key to t
        return t
    }

    fun update(state: GameState, data: TransitData, f: Fix, today: LocalDate, birthday: Boolean): RideUpdate {
        val m = state.active ?: return RideUpdate(state, null)
        if (f.accuracyM != null && f.accuracyM > MAX_ACCURACY_M) return RideUpdate(state, null)
        val r0 = m.ride
        // velocidade: a do GPS ou calculada a partir da posição anterior
        val derived = if (r0.lastLat != null && r0.lastLon != null && r0.lastSec != null && f.epochSec - r0.lastSec in 2..120)
            Geo.distanceMeters(r0.lastLat, r0.lastLon, f.lat, f.lon) / (f.epochSec - r0.lastSec) else null
        val speed = f.speedMps?.toDouble()?.takeIf { it >= 0 } ?: derived
        var ride = r0.copy(lastLat = f.lat, lastLon = f.lon, lastSec = f.epochSec)
        var s = state.copy(active = m.copy(ride = ride))
        fun withRide(st: GameState, r: RideTrack) = st.copy(active = st.active?.copy(ride = r))

        val board = data.stops[m.boardingStopId] ?: return RideUpdate(s, null)
        val dest = data.stops[m.alightingStopId] ?: return RideUpdate(s, null)
        val track = track(data, m)
        val offMax = ROUTE_MAX_M + minOf((f.accuracyM ?: 20f).toDouble(), MAX_ACC_BONUS_M)

        if (m.boardedAt == null) {
            val atStop = Geo.distanceMeters(f.lat, f.lon, board.lat, board.lon) <= radius(board, f.accuracyM)
            var event: RideEvent? = null
            if (atStop) {
                ride = ride.copy(atStopLastSec = f.epochSec)
                s = withRide(s, ride)
                if (!m.checkedIn && f.nowMin <= m.departure + 1) {
                    val ci = Game.checkIn(s, data, f.nowMin, board.lat, board.lon)
                    if (ci is CheckResult.Ok) { s = ci.state; event = RideEvent.AtStop(ci.message) }
                }
            }
            // progresso junto à paragem de entrada: o momento em que passa 20 m além dela é a partida real
            if (track != null && ride.atStopLastSec != null) {
                val p = track.project(f.lat, f.lon, 0.0, offMax, back = 0.0, ahead = 600.0)
                val prev = ride.prog; val prevSec = ride.progSec
                ride = when {
                    p == null -> ride
                    p < STOP_LINE_M -> ride.copy(prog = p, progSec = f.epochSec, depCandSec = null)
                    ride.depCandSec == null -> {
                        val cross = if (prev != null && prevSec != null && prev < STOP_LINE_M && p > prev)
                            prevSec + ((STOP_LINE_M - prev) / (p - prev) * (f.epochSec - prevSec)).toLong() else f.epochSec
                        ride.copy(prog = p, progSec = f.epochSec, depCandSec = cross)
                    }
                    else -> ride.copy(prog = p, progSec = f.epochSec)
                }
            }
            val fast = speed != null && speed >= BUS_SPEED_MPS && nearRoute(data, m.firstTripId, f)
            ride = ride.copy(fastFixes = if (fast) ride.fastFixes + 1 else 0)
            s = withRide(s, ride)
            val seen = ride.atStopLastSec
            if (ride.fastFixes >= FAST_FIXES_TO_BOARD && seen != null && f.epochSec - seen <= AT_STOP_RECENT_SEC) {
                val left = ride.depCandSec?.takeIf { it >= seen - 60 && it <= f.epochSec } ?: seen
                val actual = f.nowMin - ((f.epochSec - left) / 60.0).roundToInt()
                val b = Game.board(s, data, actual, board.lat, board.lon, f.accuracyM?.toInt(), left)
                if (b is CheckResult.Ok) {
                    val st = b.state.copy(active = b.state.active?.copy(passes = listOf(PassMark(0, depSec = f.secOfDay(left)))))
                    return RideUpdate(st, RideEvent.Boarded(b.message))
                }
            }
            return RideUpdate(s, event)
        }

        // já no autocarro: medir a passagem em cada paragem do troço
        var passes = m.passes
        if (track != null) {
            val prev = ride.prog ?: 0.0; val prevSec = ride.progSec
            // nunca anda para trás (ruído do GPS); o instante é sempre atualizado para a interpolação ficar certa
            val p = track.project(f.lat, f.lon, prev, offMax)?.coerceAtLeast(prev)
            if (p != null) {
                if (prevSec != null && p > prev) {
                    fun crossAt(line: Double): Int? =
                        if (prev < line && line <= p) f.secOfDay(prevSec + ((line - prev) / (p - prev) * (f.epochSec - prevSec)).toLong()) else null
                    for (k in 1 until track.stopIds.size) {
                        val arr = crossAt((track.stopProg[k] - STOP_LINE_M).coerceAtLeast(1.0))
                        val dep = if (k < track.stopIds.lastIndex) crossAt(track.stopProg[k] + STOP_LINE_M) else null
                        if (arr == null && dep == null) continue
                        val cur = passes.firstOrNull { it.k == k } ?: PassMark(k)
                        passes = passes.filter { it.k != k } + cur.copy(arrSec = cur.arrSec ?: arr, depSec = cur.depSec ?: dep)
                    }
                }
                ride = ride.copy(prog = p, progSec = f.epochSec)
            }
        }

        // à espera de sair no destino
        val dDest = Geo.distanceMeters(f.lat, f.lon, dest.lat, dest.lon)
        val inDest = dDest <= radius(dest, f.accuracyM)
        val slow = speed != null && speed <= WALK_SPEED_MPS
        var alightNow = false
        if (inDest) {
            if (ride.destEnterSec == null) ride = ride.copy(destEnterSec = f.epochSec, destEnterMin = f.nowMin)
            ride = if (slow) ride.copy(slowSinceSec = ride.slowSinceSec ?: f.epochSec) else ride.copy(slowSinceSec = null)
            val since = ride.slowSinceSec
            if (since != null && f.epochSec - since >= SLOW_TO_ALIGHT_SEC) alightNow = true
        } else if (ride.destEnterSec != null) {
            when {
                // saiu da zona a pé, ainda perto: saiu do autocarro e foi andando
                slow && dDest <= 400 -> alightNow = true
                // continuou no autocarro e afastou-se: não era aqui
                speed != null && speed >= BUS_SPEED_MPS && dDest > 400 -> ride = ride.copy(destEnterSec = null, destEnterMin = null, slowSinceSec = null)
            }
        }
        s = s.copy(active = s.active?.copy(ride = ride, passes = passes))
        if (alightNow) {
            val arrived = ride.destEnterMin ?: f.nowMin
            val enterSec = ride.destEnterSec ?: f.epochSec
            val records = passRecords(data, s.active ?: m, track, f, enterSec)
            val out = Game.alight(s, data, today, arrived, dest.lat, dest.lon, f.accuracyM?.toInt(), enterSec, birthday)
                ?: return RideUpdate(s, null)
            val st = out.state.copy(passes = (out.state.passes + records).takeLast(Game.MAX_PASSES))
            return RideUpdate(st, RideEvent.Arrived(out.copy(state = st)))
        }
        return RideUpdate(s, null)
    }

    /** Converte as passagens medidas em registos completos (com paragem, posição na viagem e hora do horário). */
    private fun passRecords(data: TransitData, m: ActiveMission, track: LegTrack?, f: Fix, destEnterSec: Long): List<StopPass> {
        if (track == null || m.legFromIdx < 0) return emptyList()
        val trip = data.trips.firstOrNull { it.id == m.firstTripId } ?: return emptyList()
        var marks = m.passes
        // se o troço acaba no destino e a chegada não foi apanhada pela projeção, usa a entrada na zona da paragem
        val last = track.stopIds.lastIndex
        if (track.stopIds[last] == m.alightingStopId && marks.none { it.k == last && it.arrSec != null })
            marks = marks.filter { it.k != last } + PassMark(last, arrSec = f.secOfDay(destEnterSec))
        return marks.filter { it.k in 0..last && (it.arrSec != null || it.depSec != null) }.sortedBy { it.k }.map { p ->
            val seq = m.legFromIdx + p.k
            StopPass(m.rideId, m.epochDay, m.firstLineId, m.firstTripId, track.stopIds[p.k], seq, trip.stopTimes[seq].time,
                p.arrSec, p.depSec, f.accuracyM?.toInt())
        }
    }

    /** Está perto do percurso da viagem? (sem traçado conhecido, aceita) */
    private fun nearRoute(data: TransitData, tripId: String, f: Fix): Boolean {
        val trip = data.trips.firstOrNull { it.id == tripId } ?: return true
        val pts = data.shapes[trip.patternId]?.points ?: trip.stopTimes.mapNotNull { st -> data.stops[st.stopId]?.let { it.lat to it.lon } }
        if (pts.size < 2) return true
        val tol = ROUTE_MAX_M + minOf((f.accuracyM ?: 20f).toDouble(), MAX_ACC_BONUS_M)
        return pts.zipWithNext().any { (a, b) -> Geo.distanceToSegment(f.lat, f.lon, a.first, a.second, b.first, b.second) <= tol }
    }
}
