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
)

/** O que aconteceu com esta posição. */
sealed interface RideEvent {
    data class AtStop(val message: String) : RideEvent
    data class Boarded(val message: String) : RideEvent
    data class Arrived(val outcome: MissionOutcome) : RideEvent
}

data class RideUpdate(val state: GameState, val event: RideEvent?)

/**
 * Deteção automática de entrada e saída do autocarro, sem botões:
 *
 *  - **Na paragem:** o GPS põe-no dentro da zona (geofence) da paragem de embarque → check-in.
 *  - **Entrou:** esteve na paragem há pouco (≤ 5 min) e passa a deslocar-se a velocidade de autocarro (≥ 18 km/h)
 *    em 2 posições seguidas, perto do percurso da linha, à volta da hora do autocarro. A hora real de partida é
 *    a última vez que foi visto na paragem.
 *  - **Saiu:** depois de entrar, chega à zona da paragem de destino e fica parado/a andar a pé (≤ 9 km/h) pelo menos
 *    40 s, ou afasta-se dela a pé. A hora real de chegada é quando entrou na zona. Se o autocarro passar pela
 *    paragem sem parar (continuou dentro), não conta.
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

    fun radius(stop: Stop, acc: Float?) =
        (if (stop.approx) Game.tolerance(stop) else STOP_RADIUS_M) + minOf((acc ?: 20f).toDouble(), MAX_ACC_BONUS_M)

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
            val fast = speed != null && speed >= BUS_SPEED_MPS && nearRoute(data, m.firstTripId, f)
            ride = ride.copy(fastFixes = if (fast) ride.fastFixes + 1 else 0)
            s = withRide(s, ride)
            val seen = ride.atStopLastSec
            if (ride.fastFixes >= FAST_FIXES_TO_BOARD && seen != null && f.epochSec - seen <= AT_STOP_RECENT_SEC) {
                val actual = f.nowMin - ((f.epochSec - seen) / 60.0).roundToInt()
                val b = Game.board(s, data, actual, board.lat, board.lon, f.accuracyM?.toInt(), seen)
                if (b is CheckResult.Ok) return RideUpdate(b.state, RideEvent.Boarded(b.message))
            }
            return RideUpdate(s, event)
        }

        // já no autocarro: à espera de sair no destino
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
        s = withRide(s, ride)
        if (alightNow) {
            val arrived = ride.destEnterMin ?: f.nowMin
            val out = Game.alight(s, data, today, arrived, dest.lat, dest.lon, f.accuracyM?.toInt(), ride.destEnterSec ?: f.epochSec, birthday)
                ?: return RideUpdate(s, null)
            return RideUpdate(out.state, RideEvent.Arrived(out))
        }
        return RideUpdate(s, null)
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
