package pt.tut.core

/** Como chegar a uma paragem a tempo de apanhar um autocarro concreto. */
data class CatchPlan(
    val kind: Kind,
    val stopId: String,
    /** Hora a que o autocarro passa na paragem. */
    val busTime: Int,
    val distanceM: Int,
    val walkMin: Int,
    /** Hora limite para sair (a pé ou para apanhar o primeiro autocarro). */
    val leaveBy: Int?,
    /** Viagem de autocarro até à paragem, se for a melhor opção. */
    val journey: Journey?,
    val summary: String,
) {
    enum class Kind { AT_STOP, WALK, BUS, TOO_LATE }
}

object CatchPlanner {
    /** Já está na paragem abaixo desta distância. */
    const val AT_STOP_M = 80.0
    /** Minutos de folga para chegar antes do autocarro (o autocarro pode passar adiantado). */
    const val MARGIN_MIN = BOARD_MARGIN_MIN
    /** Até aqui ir a pé é sempre preferido a apanhar outro autocarro. */
    const val ALWAYS_WALK_MIN = 12
    /** Acima disto, havendo autocarro, não se propõe ir a pé. */
    const val MAX_WALK_VS_BUS_MIN = 25

    fun plan(
        data: TransitData, planner: Planner, lat: Double, lon: Double,
        stopId: String, busTime: Int, now: Int, dayType: DayType,
    ): CatchPlan {
        val stop = data.stops.getValue(stopId)
        val dist = Geo.distanceMeters(lat, lon, stop.lat, stop.lon)
        val walk = planner.walkMinutes(lat, lon, stop.lat, stop.lon)
        val wait = busTime - now
        val distM = dist.toInt()
        if (dist <= AT_STOP_M) {
            return CatchPlan(CatchPlan.Kind.AT_STOP, stopId, busTime, distM, 0, null, null,
                if (wait <= 0) "Já está na paragem: o autocarro está a passar agora."
                else "Já está na paragem: o autocarro passa às ${formatTime(busTime)}, daqui a $wait min.")
        }
        val walkLeave = busTime - walk - MARGIN_MIN
        val walkOk = walkLeave >= now
        // outro autocarro que deixe na paragem antes desta hora (sem contar entrar já nesta paragem)
        val bus = planner.arriveBy(planner.accessFromPoint(lat, lon), listOf(StopAccess(stopId, 0)), dayType,
            busTime - MARGIN_MIN, count = 5)
            .filter { it.leaveAt >= now && it.boardingStopId != stopId }
            .maxByOrNull { it.leaveAt }
        val preferWalk = walkOk && (bus == null || walk <= ALWAYS_WALK_MIN || (walk <= MAX_WALK_VS_BUS_MIN && walkLeave >= bus.leaveAt))
        val name = stop.name
        return when {
            preferWalk -> CatchPlan(CatchPlan.Kind.WALK, stopId, busTime, distM, walk, walkLeave, null,
                "A pé: $walk min até $name ($distM m). " +
                    (if (walkLeave <= now) "Saia já!" else "Saia até às ${formatTime(walkLeave)} (daqui a ${walkLeave - now} min).") +
                    " O autocarro passa às ${formatTime(busTime)}.")
            bus != null -> {
                val first = bus.legs.first()
                CatchPlan(CatchPlan.Kind.BUS, stopId, busTime, distM, walk, bus.leaveAt, bus,
                    "De autocarro: apanhe a ${data.lines[first.trip.lineId]?.shortName ?: ""} às ${formatTime(first.departure)} em " +
                        "${data.stops[first.fromStopId]?.name} (saia às ${formatTime(bus.leaveAt)}), chega a $name às " +
                        "${formatTime(bus.arrival)}, a tempo do das ${formatTime(busTime)}." +
                        if (walkOk) " A pé seriam $walk min." else "")
            }
            else -> CatchPlan(CatchPlan.Kind.TOO_LATE, stopId, busTime, distM, walk, null, null,
                "Já não dá para apanhar o das ${formatTime(busTime)}: a pé são $walk min até $name ($distM m). Escolha um horário mais tarde.")
        }
    }
}
