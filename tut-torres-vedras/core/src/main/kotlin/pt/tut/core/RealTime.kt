package pt.tut.core

import java.time.Instant
import java.time.ZoneId

/*
 * Tempo real (experimental, só no piloto): previsões em direto vistas no motor de horários oficial da Barraqueiro Oeste.
 * Quem pergunta ao motor oficial é a base de dados partilhada (função rt_live); a app só fala com a base de dados.
 *
 * Regra: quando se vê um autocarro atrasado numa paragem, o atraso aplica-se ao resto dessa volta (viagem).
 * A volta seguinte volta ao horário: o autocarro acerta o tempo no Terminal.
 */

/**
 * Uma previsão em direto para uma paragem.
 * @param line número da linha ("799")
 * @param eta hora prevista de passagem (minutos desde a meia-noite)
 * @param next hora de horário que vem a seguir na lista oficial (nulo = não há mais hoje)
 * @param back quantas posições antes de [next] está esta previsão (1 = imediatamente antes)
 * @param atSec quando foi vista (segundos Unix)
 * @param sched hora de horário oficial desta passagem, quando o servidor a conhece (o atraso é [eta] − [sched])
 */
data class LiveObs(
    val line: String, val stopId: String, val eta: Int, val back: Int, val next: Int?,
    val vehicle: String? = null, val lat: Double? = null, val lon: Double? = null, val atSec: Long = 0,
    val sched: Int? = null,
)

/** Atraso em direto de uma viagem (volta): visto na paragem [stopId], onde devia passar às [scheduled] e passa às [eta]. */
data class TripDelay(
    val tripId: String, val delayMin: Int, val stopId: String, val scheduled: Int, val eta: Int,
    val vehicle: String?, val lat: Double?, val lon: Double?, val atSec: Long,
)

/** Atrasos em direto conhecidos neste momento, por viagem. */
data class LiveDelays(private val byTrip: Map<String, TripDelay>) {
    operator fun get(tripId: String): TripDelay? = byTrip[tripId]
    val size get() = byTrip.size
    val all get() = byTrip.values

    companion object { val EMPTY = LiveDelays(emptyMap()) }
}

object RealTime {
    /** Uma observação vale durante este tempo (uma volta dura cerca de 40 min). */
    const val MAX_AGE_SEC = 50 * 60L
    /** A posição GPS do autocarro só se usa se for mesmo recente. */
    const val GPS_FRESH_SEC = 75L
    /** Atrasos fora disto são tratados como engano na correspondência e ignorados. */
    const val MIN_DELAY = -5
    const val MAX_DELAY = 60
    /** Diferença máxima entre a hora de horário oficial e a nossa para serem a mesma passagem. */
    private const val SCHEDULE_TOLERANCE = 6

    private val lisbon: ZoneId = ZoneId.of("Europe/Lisbon")

    /** Passagens (viagem, hora) de uma linha numa paragem, por ordem. Não conta a chegada ao fim da viagem. */
    fun passes(data: TransitData, lineId: String, stopId: String, dayType: DayType): List<Pair<Trip, Int>> =
        data.tripsAtStop[stopId].orEmpty()
            .filter { (t, i) -> t.lineId == lineId && t.dayType == dayType && i < t.stopTimes.lastIndex }
            .map { (t, i) -> t to t.stopTimes[i].time }
            .sortedBy { it.second }

    /** A que viagem do horário corresponde esta previsão, e com que atraso. Nulo se não for possível saber. */
    fun match(data: TransitData, dayType: DayType, o: LiveObs): TripDelay? {
        val line = data.lines.values.firstOrNull { it.shortName == o.line } ?: return null
        val s = passes(data, line.id, o.stopId, dayType)
        if (s.isEmpty()) return null
        if (o.sched != null) {
            // o servidor sabe a hora de horário oficial: a volta é a da nossa passagem mais próxima dessa hora
            // (nas paragens onde o autocarro passa duas vezes por volta, ambas são da mesma volta)
            val (trip, scheduled) = s.minByOrNull { Math.abs(it.second - o.sched) } ?: return null
            val delay = o.eta - o.sched
            if (Math.abs(scheduled - o.sched) > SCHEDULE_TOLERANCE || delay !in MIN_DELAY..MAX_DELAY) return null
            return TripDelay(trip.id, delay, o.stopId, scheduled, o.eta, o.vehicle, o.lat, o.lon, o.atSec)
        }
        // sem a hora oficial: pela posição na lista (pode falhar uns 3 min onde a lista oficial só tem uma passagem por volta)
        if (o.back < 1) return null
        val anchor = if (o.next == null) s.size else {
            val i = s.indices.minByOrNull { Math.abs(s[it].second - o.next) } ?: return null
            if (Math.abs(s[i].second - o.next) > SCHEDULE_TOLERANCE) return null
            i
        }
        val (trip, scheduled) = s.getOrNull(anchor - o.back) ?: return null
        val delay = o.eta - scheduled
        if (delay !in MIN_DELAY..MAX_DELAY) return null
        return TripDelay(trip.id, delay, o.stopId, scheduled, o.eta, o.vehicle, o.lat, o.lon, o.atSec)
    }

    /**
     * Atrasos em vigor: para cada viagem, a observação mais recente. Ficam de fora as observações antigas,
     * as que diziam "passa agora" (ou antes) quando foram vistas e as viagens que entretanto acabaram (a volta seguinte volta ao horário).
     * @param nowSec agora (segundos Unix)
     */
    fun delays(data: TransitData, dayType: DayType, obs: List<LiveObs>, nowSec: Long): LiveDelays {
        val nowMin = minuteOfDay(nowSec)
        val tripEnd = HashMap<String, Int>()
        val best = HashMap<String, TripDelay>()
        for (o in obs) {
            if (nowSec - o.atSec > MAX_AGE_SEC || o.atSec > nowSec + 120) continue
            // "passa agora" não é previsão: quando o motor oficial perde o autocarro de vista, mostra a hora atual
            // em todas as paragens, até nas que ele já passou (visto no sábado 5/12 às 12:30 na linha 797)
            if (o.eta <= minuteOfDay(o.atSec)) continue
            val d = match(data, dayType, o) ?: continue
            val end = tripEnd.getOrPut(d.tripId) { data.trips.first { it.id == d.tripId }.stopTimes.last().time }
            if (nowMin > end + d.delayMin + 2) continue
            val cur = best[d.tripId]
            if (cur == null || d.atSec > cur.atSec) best[d.tripId] = d
        }
        return if (best.isEmpty()) LiveDelays.EMPTY else LiveDelays(best)
    }

    /** Minutos desde a meia-noite, na hora de Lisboa. */
    fun minuteOfDay(epochSec: Long): Int =
        Instant.ofEpochSecond(epochSec).atZone(lisbon).toLocalTime().let { it.hour * 60 + it.minute }

    /** "+5 min", "a horas", "2 min adiantado". */
    fun delayText(delayMin: Int): String = when {
        delayMin >= 1 -> "+$delayMin min"
        delayMin <= -1 -> "${-delayMin} min adiantado"
        else -> "a horas"
    }
}
