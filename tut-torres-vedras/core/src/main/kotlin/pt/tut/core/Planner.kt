package pt.tut.core

/** Uma partida de uma paragem (para o ecrã "próximos autocarros"). */
data class Departure(val trip: Trip, val stopId: String, val time: Int, val index: Int)

class Planner(
    private val data: TransitData,
    /** Tempo mínimo para mudar de autocarro na mesma paragem. */
    private val minTransferMin: Int = 3,
    /** Máximo de minutos de espera num transbordo. */
    private val maxTransferWaitMin: Int = 60,
    /** Distância máxima a pé entre duas paragens para mudar de autocarro. */
    private val maxTransferWalkMeters: Double = 450.0,
    /** Rede pedonal: com ela as distâncias a pé são medidas pelas ruas; sem ela, em linha reta com fator de desvio. */
    val walk: WalkGraph? = null,
) {
    /** Minutos a pé entre dois pontos (pelas ruas quando há rede pedonal). */
    fun walkMinutes(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Int =
        walk?.distances(fromLat, fromLon, listOf(toLat to toLon), 8000.0)?.firstOrNull()?.let { Geo.walkMinutesOnStreets(it) }
            ?: Geo.walkMinutes(Geo.distanceMeters(fromLat, fromLon, toLat, toLon))

    /**
     * Paragens a pé a partir de um ponto, ordenadas pelos minutos a pé. Os candidatos são escolhidos em linha reta
     * (até [maxMeters]) e depois medidos pelas ruas: uma paragem do outro lado de um campo ou de uma via rápida
     * fica com o tempo real a pé.
     */
    private fun walkAccess(lat: Double, lon: Double, maxMeters: Double, limit: Int, exclude: String? = null): List<StopAccess> {
        val cands = data.nearestStops(lat, lon, limit = limit * 3 + 2, maxMeters = maxMeters).filter { it.first.id != exclude }
        val g = walk
        val road = g?.distances(lat, lon, cands.map { it.first.lat to it.first.lon }, maxMeters * 2.5)
        return cands.mapIndexedNotNull { i, (s, d) ->
            if (road == null) StopAccess(s.id, Geo.walkMinutes(d))
            else road[i]?.takeIf { it <= maxMeters * 1.6 }?.let { StopAccess(s.id, Geo.walkMinutesOnStreets(it)) }
        }.sortedBy { it.walkMin }.take(limit)
    }

    /** Paragens próximas umas das outras (para mudar de autocarro a pé). */
    val walkLinks: Map<String, List<StopAccess>> = data.stops.values.associate { a ->
        a.id to walkAccess(a.lat, a.lon, maxTransferWalkMeters, 20, exclude = a.id)
    }

    /** Minutos a pé entre duas paragens. */
    fun walkBetween(a: String, b: String): Int? {
        val sa = data.stops[a] ?: return null; val sb = data.stops[b] ?: return null
        return walkMinutes(sa.lat, sa.lon, sb.lat, sb.lon)
    }

    /** Próximas partidas numa paragem (exclui viagens que terminam nesta paragem). */
    fun nextDepartures(stopId: String, dayType: DayType, fromTime: Int, limit: Int = 10): List<Departure> =
        data.tripsAtStop[stopId].orEmpty()
            .filter { (t, i) -> t.dayType == dayType && i < t.stopTimes.lastIndex && t.stopTimes[i].time >= fromTime }
            .map { (t, i) -> Departure(t, stopId, t.stopTimes[i].time, i) }
            .sortedBy { it.time }
            .take(limit)

    /**
     * "Tenho de estar no destino às [deadline]": devolve até [count] alternativas,
     * da que permite sair mais tarde para a que obriga a sair mais cedo.
     */
    fun arriveBy(
        origins: List<StopAccess>, destinations: List<StopAccess>,
        dayType: DayType, deadline: Int, count: Int = 3,
    ): List<Journey> =
        allJourneys(origins, destinations, dayType)
            .filter { it.arriveAt <= deadline }
            .sortedWith(compareByDescending<Journey> { it.leaveAt }.thenBy { it.transfers })
            .let(::distinctByDeparture)
            .take(count)

    /**
     * "Quero sair às [time]" / "quando passa o próximo": as [count] próximas alternativas.
     * Conta tudo o que ainda se consegue apanhar saindo às [time] (mesmo à justa, sem a folga).
     */
    fun departAfter(
        origins: List<StopAccess>, destinations: List<StopAccess>,
        dayType: DayType, time: Int, count: Int = 3,
    ): List<Journey> =
        allJourneys(origins, destinations, dayType)
            .filter { it.lastLeave >= time }
            .sortedWith(compareBy<Journey> { it.arriveAt }.thenByDescending { it.leaveAt }.thenBy { it.transfers })
            .let(::distinctByDeparture)
            .sortedBy { it.leaveAt }
            .take(count)

    /** Remove alternativas que partem no mesmo autocarro, à mesma hora, da mesma paragem. */
    private fun distinctByDeparture(list: List<Journey>): List<Journey> =
        list.distinctBy { Triple(it.legs.first().trip.id, it.boardingStopId, it.departure) }

    /**
     * Enumera viagens diretas e com 1 transbordo e fica só com as não dominadas
     * (nenhuma outra sai mais tarde, chega mais cedo e tem menos ou iguais transbordos).
     */
    fun allJourneys(origins: List<StopAccess>, destinations: List<StopAccess>, dayType: DayType): List<Journey> {
        val destWalk = destinations.associate { it.stopId to it.walkMin }
        val result = mutableListOf<Journey>()

        for (o in origins) {
            if (o.stopId in destWalk) continue // já está no destino
            for ((t1, i) in data.tripsAtStop[o.stopId].orEmpty()) {
                if (t1.dayType != dayType) continue
                val st = t1.stopTimes
                for (k in i + 1..st.lastIndex) {
                    val x = st[k]
                    val dw = destWalk[x.stopId]
                    val leg1 = Leg(t1, o.stopId, x.stopId, st[i].time, x.time)
                    if (dw != null) {
                        result += Journey(listOf(leg1), o.walkMin, dw)
                        break // não faz sentido continuar no mesmo autocarro depois do destino
                    }
                    // transbordo em X, ou numa paragem próxima (a pé)
                    val transferPoints = listOf(StopAccess(x.stopId, 0)) + walkLinks[x.stopId].orEmpty()
                    for (tp in transferPoints) {
                        if (tp.stopId in destWalk && tp.walkMin > 0) {
                            // sair em X e ir a pé até ao destino: já coberto pelo acesso a pé do destino
                            continue
                        }
                        val ready = x.time + tp.walkMin + if (tp.walkMin == 0) minTransferMin else 1
                        for ((t2, m) in data.tripsAtStop[tp.stopId].orEmpty()) {
                            if (t2.dayType != dayType || t2.lineId == t1.lineId && t2.headsign == t1.headsign) continue
                            val dep2 = t2.stopTimes[m].time
                            if (dep2 < ready || dep2 - x.time > maxTransferWaitMin) continue
                            val st2 = t2.stopTimes
                            for (n in m + 1..st2.lastIndex) {
                                val dw2 = destWalk[st2[n].stopId] ?: continue
                                result += Journey(
                                    listOf(leg1, Leg(t2, tp.stopId, st2[n].stopId, dep2, st2[n].time)),
                                    o.walkMin, dw2, listOf(tp.walkMin),
                                )
                                break
                            }
                        }
                    }
                }
            }
        }
        return paretoFilter(result)
    }

    private fun paretoFilter(js: List<Journey>): List<Journey> =
        js.filter { j ->
            js.none { o ->
                o !== j && o.leaveAt >= j.leaveAt && o.arriveAt <= j.arriveAt && o.transfers <= j.transfers &&
                    (o.leaveAt > j.leaveAt || o.arriveAt < j.arriveAt || o.transfers < j.transfers)
            }
        }

    // ---- utilitários para construir origens/destinos ----

    /** Paragens a uma distância razoável a pé de um ponto (sempre pelo menos a mais próxima). */
    fun accessFromPoint(lat: Double, lon: Double, maxMeters: Double = 800.0, limit: Int = 5): List<StopAccess> {
        return walkAccess(lat, lon, maxMeters, limit).ifEmpty {
            data.nearestStops(lat, lon, limit = 1).map { (s, d) -> StopAccess(s.id, Geo.walkMinutes(d)) }
        }
    }

    fun accessForPlace(place: SavedPlace): List<StopAccess> =
        if (place.lat != null && place.lon != null) {
            val near = accessFromPoint(place.lat, place.lon)
            if (near.any { it.stopId == place.stopId }) near
            else near + StopAccess(place.stopId, data.stops[place.stopId]?.let {
                walkMinutes(place.lat, place.lon, it.lat, it.lon)
            } ?: 0)
        } else listOf(StopAccess(place.stopId, 0))
}
