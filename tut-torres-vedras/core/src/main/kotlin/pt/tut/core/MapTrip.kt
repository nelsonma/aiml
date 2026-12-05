package pt.tut.core

/** Uma opção para ir de onde estou até ao sítio tocado no mapa: de autocarro ou só a pé. */
data class TripOption(
    val journey: Journey?,
    /** Minutos a pé quando a opção é ir só a pé. */
    val walkOnlyMin: Int?,
    val leaveAt: Int,
    val arriveAt: Int,
) {
    val durationMin get() = arriveAt - leaveAt
    val isWalk get() = journey == null
}

data class TripResult(
    val options: List<TripOption>,
    /** Mensagem quando não há opções (ou já está lá). */
    val message: String?,
    /** Paragem de destino usada (a tocada ou a mais próxima do ponto). */
    val destStopId: String?,
)

/** Planeamento a partir do mapa: da minha posição para uma paragem ou para um ponto qualquer. */
object MapTrip {
    /** Raio de procura de paragens à volta de um ponto tocado no mapa. */
    const val DEST_RADIUS_M = 800.0
    /** Ir a pé só é proposto até aqui. */
    const val MAX_WALK_MIN = 45

    /** Hora sugerida para a volta: uma hora depois de chegar, arredondada ao quarto de hora seguinte (no máximo 23:45). */
    fun defaultReturn(arriveAt: Int): Int = ((arriveAt + 60 + 14) / 15 * 15).coerceAtMost(23 * 60 + 45)

    /**
     * @param toStopId paragem tocada (ou nulo para um ponto qualquer: usa as paragens mais próximas)
     * @param arriveBy hora a que quer chegar; nulo = sair agora (as 3 que chegam mais cedo)
     * @param now minutos desde a meia-noite do dia do planeamento a partir dos quais se pode sair
     *            (a hora atual se for hoje, 0 se for outro dia)
     * @param planned [now] é uma hora combinada para mais tarde ("Sair às…", a volta, amanhã): só servem as opções a
     *            que se chega com a folga [BOARD_MARGIN_MIN]. Se for mesmo agora, também aparecem as que estão à justa.
     */
    fun plan(
        data: TransitData, planner: Planner,
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, toStopId: String?,
        arriveBy: Int?, dayType: DayType, now: Int, count: Int = 3, planned: Boolean = false,
    ): TripResult {
        val dest = toStopId?.let { data.stops[it] }
        val (tLat, tLon) = dest?.let { it.lat to it.lon } ?: (toLat to toLon)
        val destStops = if (dest != null) listOf(StopAccess(dest.id, 0))
            else planner.accessFromPoint(tLat, tLon, DEST_RADIUS_M, 5)
        val destStopId = dest?.id ?: destStops.minByOrNull { it.walkMin }?.stopId
        val directWalk = planner.walkMinutes(fromLat, fromLon, tLat, tLon)
        if (directWalk <= 3) return TripResult(emptyList(), "Já está aí: fica a $directWalk min a pé.", destStopId)

        val origins = planner.accessFromPoint(fromLat, fromLon)
        val inTime = { j: Journey -> (if (planned) j.leaveAt else j.lastLeave) >= now }
        val bus: List<TripOption> = if (arriveBy == null) {
            planner.departAfter(origins, destStops, dayType, now, count = 12)
                .filter(inTime)
                .map { TripOption(it, null, maxOf(it.leaveAt, now), it.arriveAt) }
        } else {
            planner.arriveBy(origins, destStops, dayType, arriveBy, count = 12)
                .filter(inTime)
                .map { TripOption(it, null, maxOf(it.leaveAt, now), it.arriveAt) }
        }
        val walk = directWalk.takeIf { it <= MAX_WALK_MIN }?.let { w ->
            if (arriveBy == null) TripOption(null, w, now, now + w)
            else TripOption(null, w, arriveBy - w, arriveBy).takeIf { it.leaveAt >= now }
        }
        val all = (bus + listOfNotNull(walk)).distinctBy { o ->
            o.journey?.let { Triple(it.legs.first().trip.id, it.legs.last().trip.id, it.boardingStopId) } ?: "walk"
        }
        val chosen = if (arriveBy == null) {
            // as que chegam mais cedo; em empate, a que demora menos
            all.sortedWith(compareBy<TripOption> { it.arriveAt }.thenBy { it.durationMin }).take(count)
        } else {
            // as que deixam sair mais tarde (chegando a tempo)
            all.sortedWith(compareByDescending<TripOption> { it.leaveAt }.thenBy { it.durationMin }).take(count)
        }
        val message = when {
            chosen.isNotEmpty() -> null
            arriveBy != null && arriveBy <= now -> "Essa hora já passou. Escolha uma hora mais tarde."
            arriveBy != null -> "Não há autocarros que cheguem até às ${formatTime(arriveBy)}. Experimente outra hora."
            else -> "Não há mais autocarros hoje para lá."
        }
        return TripResult(chosen, message, destStopId)
    }
}

/** Posição prevista de um autocarro: pelo horário, ou corrigida com o atraso visto em direto. */
data class BusPosition(
    val trip: Trip,
    val lat: Double,
    val lon: Double,
    /** Próxima paragem e hora prevista (já com o atraso, se for conhecido). */
    val nextStopId: String,
    val nextTime: Int,
    /** Atraso visto em direto nesta volta (nulo = só horário). */
    val delayMin: Int? = null,
    /** A posição é o GPS do autocarro (visto há instantes), não uma estimativa. */
    val gps: Boolean = false,
    /** Parado à espera da próxima partida: [trip] é a volta que vai fazer, [nextStopId]/[nextTime] de onde e quando sai. */
    val waiting: Boolean = false,
)

object BusPositions {
    /**
     * Autocarros em circulação agora, segundo o horário. [nowSec] = segundos desde a meia-noite.
     * Com [live], as voltas com atraso visto em direto são desenhadas onde devem estar com esse atraso
     * (ou no GPS do autocarro, se foi visto há instantes: [nowEpochSec] = agora em segundos Unix).
     */
    fun predict(data: TransitData, dayType: DayType, nowSec: Int, live: LiveDelays = LiveDelays.EMPTY, nowEpochSec: Long = 0): List<BusPosition> {
        val out = mutableListOf<BusPosition>()
        for (t in data.trips) {
            if (t.dayType != dayType) continue
            val d = live[t.id]
            val delay = d?.delayMin ?: 0
            val nowMin = nowSec / 60.0 - delay
            val sts = t.stopTimes
            if (nowMin < sts.first().time || nowMin >= sts.last().time) continue
            var k = 0
            while (k < sts.lastIndex - 1 && sts[k + 1].time <= nowMin) k++
            val a = sts[k]; val b = sts[k + 1]
            val f = if (b.time > a.time) ((nowMin - a.time) / (b.time - a.time)).coerceIn(0.0, 1.0) else 1.0
            val gps = d != null && d.lat != null && d.lon != null && nowEpochSec - d.atSec in 0..RealTime.GPS_FRESH_SEC
            val pos = (if (gps) d!!.lat!! to d.lon!! else positionBetween(data, t, k, f)) ?: continue
            out += BusPosition(t, pos.first, pos.second, b.stopId, b.time + delay, d?.delayMin, gps)
        }
        return out
    }

    /** Antes da primeira volta do dia, o autocarro aparece à espera a partir destes minutos antes da partida. */
    const val FIRST_WAIT_MIN = 15

    /**
     * Autocarros parados entre voltas, à espera da próxima partida (no sítio de onde ela sai, normalmente o Terminal).
     * Cada volta é feita pelo autocarro da mesma linha que ficou livre há mais tempo; se nenhum estiver livre, por
     * mais um autocarro. É uma suposição pelo horário: entre voltas o autocarro pode ir fazer outra linha.
     */
    fun waiting(data: TransitData, dayType: DayType, nowSec: Int, live: LiveDelays = LiveDelays.EMPTY): List<BusPosition> {
        val nowMin = nowSec / 60.0
        val out = mutableListOf<BusPosition>()
        val byLine = data.trips.filter { it.dayType == dayType && it.stopTimes.size >= 2 }.groupBy { it.lineId }
        for (trips in byLine.values) {
            val lastOfBus = ArrayList<Trip>()   // a última volta de cada autocarro desta linha
            for (t in trips.sortedBy { it.stopTimes.first().time }) {
                val start = t.stopTimes.first().time
                val i = lastOfBus.indices.filter { lastOfBus[it].stopTimes.last().time <= start }
                    .minByOrNull { lastOfBus[it].stopTimes.last().time }
                val prev = i?.let { lastOfBus[it] }
                if (i != null) lastOfBus[i] = t else lastOfBus += t
                if (start <= nowMin) continue
                // espera desde que acabou a volta anterior (com o atraso visto em direto, se houver)
                val since = if (prev != null) prev.stopTimes.last().time + (live[prev.id]?.delayMin ?: 0) else start - FIRST_WAIT_MIN
                if (nowMin < since) continue
                val first = t.stopTimes.first()
                val stop = data.stops[first.stopId] ?: continue
                out += BusPosition(t, stop.lat, stop.lon, first.stopId, start, waiting = true)
            }
        }
        return out.sortedWith(compareBy({ it.nextTime }, { it.trip.lineId }))
    }

    /** Ponto a fração [f] do caminho entre a paragem [k] e a seguinte, pelas ruas quando há traçado. */
    private fun positionBetween(data: TransitData, t: Trip, k: Int, f: Double): Pair<Double, Double>? {
        val sa = data.stops[t.stopTimes[k].stopId] ?: return null
        val sb = data.stops[t.stopTimes[k + 1].stopId] ?: return null
        val shape = data.shapes[t.patternId]
        val path: List<Pair<Double, Double>> =
            if (shape != null && shape.stopShapeIdx.size == t.stopTimes.size) {
                val i = shape.stopShapeIdx[k]; val j = shape.stopShapeIdx[k + 1]
                if (i in 0 until j && j < shape.points.size) listOf(sa.lat to sa.lon) + shape.points.subList(i, j + 1) + listOf(sb.lat to sb.lon)
                else listOf(sa.lat to sa.lon, sb.lat to sb.lon)
            } else listOf(sa.lat to sa.lon, sb.lat to sb.lon)
        return along(path, f)
    }

    fun along(path: List<Pair<Double, Double>>, f: Double): Pair<Double, Double> {
        if (path.size == 1) return path[0]
        val seg = path.zipWithNext { p, q -> Geo.distanceMeters(p.first, p.second, q.first, q.second) }
        val total = seg.sum()
        if (total <= 0) return path.first()
        var left = total * f
        for ((i, d) in seg.withIndex()) {
            if (left <= d || i == seg.lastIndex) {
                val r = if (d > 0) (left / d).coerceIn(0.0, 1.0) else 0.0
                val p = path[i]; val q = path[i + 1]
                return (p.first + (q.first - p.first) * r) to (p.second + (q.second - p.second) * r)
            }
            left -= d
        }
        return path.last()
    }
}
