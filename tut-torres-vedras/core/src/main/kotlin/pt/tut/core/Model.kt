package pt.tut.core

import kotlinx.serialization.Serializable

/** Tipo de dia para efeitos de horário. Feriados usam o horário de domingo. */
enum class DayType { WEEKDAY, SATURDAY, SUNDAY_HOLIDAY }

/** [approx] = coordenadas estimadas (ainda não confirmadas no local). */
data class Stop(val id: String, val name: String, val lat: Double, val lon: Double, val approx: Boolean = false)

data class Line(val id: String, val shortName: String, val name: String, val color: String)

data class StopTime(val stopId: String, val time: Int) // minutos desde a meia-noite

data class Trip(
    val id: String,
    val lineId: String,
    val headsign: String,
    val dayType: DayType,
    val stopTimes: List<StopTime>,
    val patternId: String = "",
)

/** Traçado de um padrão; [stopShapeIdx] dá, para cada paragem do padrão, o índice do ponto correspondente. */
data class PatternShape(val lineId: String, val points: List<Pair<Double, Double>>, val stopShapeIdx: List<Int>)

/** Um troço feito dentro de um único autocarro. */
data class Leg(
    val trip: Trip,
    val fromStopId: String,
    val toStopId: String,
    val departure: Int,
    val arrival: Int,
)

/**
 * Folga para chegar à paragem antes da hora de horário: o autocarro pode passar adiantado (visto no sábado 5/12/2026:
 * a 797 ia 3 a 4 min adiantada a meio da volta) e nada é pior do que mandar alguém para a paragem com o autocarro já
 * passado. Valor PROVISÓRIO: é para acertar com as medições (amostragem do tempo real e viagens registadas).
 */
const val BOARD_MARGIN_MIN = 3

/**
 * Uma viagem completa: caminhar até à paragem, uma ou mais [legs] e caminhar até ao destino.
 * [leaveAt] é a hora a que se deve sair (do sítio atual) para chegar à paragem com [BOARD_MARGIN_MIN] de folga,
 * [lastLeave] a hora limite (sem folga nenhuma) e [arriveAt] a hora de chegada ao destino final.
 */
data class Journey(
    val legs: List<Leg>,
    val walkToStopMin: Int,
    val walkFromStopMin: Int,
    /** Minutos a pé entre paragens em cada mudança (0 = mesma paragem). */
    val transferWalkMin: List<Int> = emptyList(),
) {
    val totalWalkMin get() = walkToStopMin + walkFromStopMin + transferWalkMin.sum()
    val boardingStopId get() = legs.first().fromStopId
    val alightingStopId get() = legs.last().toStopId
    val departure get() = legs.first().departure
    val arrival get() = legs.last().arrival
    val lastLeave get() = departure - walkToStopMin
    val leaveAt get() = lastLeave - BOARD_MARGIN_MIN
    val arriveAt get() = arrival + walkFromStopMin
    val transfers get() = legs.size - 1
}

/** Ponto de partida/chegada candidato: uma paragem e os minutos a pé até lá. */
data class StopAccess(val stopId: String, val walkMin: Int)

// ----- Dados do utilizador -----

@Serializable
data class SavedPlace(
    val id: String,
    val name: String,              // "Casa", "Escola", ...
    val stopId: String,            // paragem associada
    val lat: Double? = null,       // coordenadas opcionais do sítio real
    val lon: Double? = null,
    val aliases: List<String> = emptyList(),
)

@Serializable
enum class RoutineMode { NEXT, ARRIVE_BY, DEPART_AT }

@Serializable
data class Routine(
    val id: String,
    val name: String,                  // ex.: "Ir para a escola"
    val originStopId: String? = null,  // null = usar a localização atual
    val destinationPlaceId: String? = null,
    val destinationStopId: String? = null,
    val mode: RoutineMode = RoutineMode.NEXT,
    val time: Int? = null,             // minutos desde a meia-noite (ARRIVE_BY / DEPART_AT)
)

/**
 * Volta de uma "ida e volta": sair de [fromName] (o destino da ida) a partir das [departAt] do dia [epochDay],
 * de regresso ao ponto de onde se partiu ([toLat], [toLon]).
 */
@Serializable
data class PlannedReturn(val epochDay: Long, val departAt: Int, val fromName: String, val toLat: Double, val toLon: Double)

@Serializable
data class StopPosition(val lat: Double, val lon: Double)

@Serializable
data class UserData(
    /** Posições de paragens corrigidas pelo utilizador ("estou nesta paragem"). */
    val stopPositions: Map<String, StopPosition> = emptyMap(),
    val favoriteStopIds: List<String> = emptyList(),
    val places: List<SavedPlace> = emptyList(),
    val routines: List<Routine> = emptyList(),
)

fun formatTime(min: Int): String {
    val m = ((min % 1440) + 1440) % 1440
    return "%02d:%02d".format(m / 60, m % 60)
}

fun parseTime(hhmm: String): Int {
    val (h, m) = hhmm.trim().split(":").map { it.toInt() }
    return h * 60 + m
}
