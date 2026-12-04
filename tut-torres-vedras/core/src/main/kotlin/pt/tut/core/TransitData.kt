package pt.tut.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Formato do ficheiro de dados (tut_data.json). Compacto e fácil de editar à mão:
 * cada linha tem "padrões" (sequência de paragens com o tempo desde o início em minutos)
 * e horários de partida da primeira paragem por tipo de dia.
 * Ver docs/FORMATO_DADOS.md.
 */

@Serializable
data class FeedFile(
    val version: String,
    val source: String = "",
    val isSample: Boolean = false,
    val stops: List<FeedStop>,
    val lines: List<FeedLine>,
)

@Serializable
data class FeedStop(val id: String, val name: String, val lat: Double, val lon: Double, val approx: Boolean = false)

@Serializable
data class FeedLine(
    val id: String,
    val shortName: String,
    val name: String,
    val color: String = "#1565C0",
    val patterns: List<FeedPattern>,
)

@Serializable
data class FeedPattern(
    val id: String,
    val headsign: String,
    val stops: List<FeedPatternStop>,
    val schedules: List<FeedSchedule>,
)

@Serializable
data class FeedPatternStop(val stop: String, val offset: Int)

@Serializable
data class FeedSchedule(
    /** WEEKDAY, SATURDAY, SUNDAY, HOLIDAY (SUNDAY e HOLIDAY são equivalentes). */
    val days: List<String>,
    val departures: List<String> = emptyList(),
    val every: FeedFrequency? = null,
)

@Serializable
data class FeedFrequency(val from: String, val to: String, val minutes: Int)

/** Rede carregada e indexada, pronta para consultas. */
class TransitData(
    val version: String,
    val source: String,
    val isSample: Boolean,
    val stops: Map<String, Stop>,
    val lines: Map<String, Line>,
    val trips: List<Trip>,
) {
    /** Para cada paragem: (viagem, índice da paragem na viagem). */
    val tripsAtStop: Map<String, List<Pair<Trip, Int>>> =
        trips.flatMap { t -> t.stopTimes.mapIndexed { i, st -> st.stopId to (t to i) } }
            .groupBy({ it.first }, { it.second })

    /** Há paragens com coordenadas apenas estimadas? */
    val hasApproxStops get() = stops.values.any { it.approx }

    /** Aplica as posições corrigidas pelo utilizador. */
    fun withStopPositions(positions: Map<String, StopPosition>): TransitData {
        if (positions.isEmpty()) return this
        val newStops = stops.mapValues { (id, s) ->
            positions[id]?.let { s.copy(lat = it.lat, lon = it.lon, approx = false) } ?: s
        }
        return TransitData(version, source, isSample, newStops, lines, trips)
    }

    /** Linhas que passam em cada paragem. */
    fun linesAtStop(stopId: String): List<Line> =
        tripsAtStop[stopId].orEmpty().map { it.first.lineId }.distinct().mapNotNull { lines[it] }
            .sortedBy { it.shortName }

    fun nearestStops(lat: Double, lon: Double, limit: Int = 10, maxMeters: Double = Double.MAX_VALUE) =
        stops.values.map { it to Geo.distanceMeters(lat, lon, it.lat, it.lon) }
            .filter { it.second <= maxMeters }
            .sortedBy { it.second }
            .take(limit)

    /** Pesquisa de paragens pelo nome (sem acentos, sem maiúsculas). */
    fun searchStops(query: String): List<Stop> {
        val q = TextNorm.normalize(query)
        if (q.isBlank()) return stops.values.sortedBy { it.name }
        return stops.values.filter { TextNorm.normalize(it.name).contains(q) }.sortedBy { it.name }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): TransitData = fromFeed(json.decodeFromString(FeedFile.serializer(), text))

        fun fromFeed(feed: FeedFile): TransitData {
            val stops = feed.stops.associate { it.id to Stop(it.id, it.name, it.lat, it.lon, it.approx) }
            val lines = feed.lines.associate { it.id to Line(it.id, it.shortName, it.name, it.color) }
            val trips = mutableListOf<Trip>()
            for (line in feed.lines) for (p in line.patterns) {
                p.stops.forEach { require(it.stop in stops) { "Paragem desconhecida '${it.stop}' em ${p.id}" } }
                for (s in p.schedules) {
                    val dayTypes = s.days.map { dayTypeOf(it) }.toSet()
                    val starts = s.departures.map(::parseTime).toMutableList()
                    s.every?.let { f ->
                        var t = parseTime(f.from)
                        while (t <= parseTime(f.to)) { starts += t; t += f.minutes }
                    }
                    for (dt in dayTypes) for (start in starts.distinct().sorted()) {
                        trips += Trip(
                            id = "${p.id}-${dt.name}-${formatTime(start)}",
                            lineId = line.id,
                            headsign = p.headsign,
                            dayType = dt,
                            stopTimes = p.stops.map { StopTime(it.stop, start + it.offset) },
                        )
                    }
                }
            }
            return TransitData(feed.version, feed.source, feed.isSample, stops, lines, trips)
        }

        fun dayTypeOf(s: String): DayType = when (s.uppercase()) {
            "WEEKDAY", "UTEIS", "ÚTEIS" -> DayType.WEEKDAY
            "SATURDAY", "SABADO", "SÁBADO" -> DayType.SATURDAY
            "SUNDAY", "HOLIDAY", "DOMINGO", "FERIADO" -> DayType.SUNDAY_HOLIDAY
            else -> throw IllegalArgumentException("Tipo de dia desconhecido: $s")
        }
    }
}

object TextNorm {
    fun normalize(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9: ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
