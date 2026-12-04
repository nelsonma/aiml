package pt.tut.core

import kotlin.math.*

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0
    /** Velocidade média a pé (m/min) e fator de desvio (as ruas não são em linha reta). */
    const val WALK_SPEED_M_PER_MIN = 80.0
    const val DETOUR_FACTOR = 1.3

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a))
    }

    /** Minutos a pé a partir da distância em linha reta (estimativa com fator de desvio). */
    fun walkMinutes(meters: Double): Int =
        ceil(meters * DETOUR_FACTOR / WALK_SPEED_M_PER_MIN).toInt()

    /** Minutos a pé a partir da distância já medida pelas ruas. */
    fun walkMinutesOnStreets(meters: Double): Int = ceil(meters / WALK_SPEED_M_PER_MIN).toInt()

    /** Distância (m) de um ponto a um segmento, em aproximação plana (boa para distâncias curtas). */
    fun distanceToSegment(lat: Double, lon: Double, aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val k = cos(Math.toRadians(lat)) * 111_320.0
        val ax = aLon * k; val ay = aLat * 111_320.0; val bx = bLon * k; val by = bLat * 111_320.0
        val px = lon * k; val py = lat * 111_320.0
        val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0.0, 1.0)
        return hypot(px - ax - t * dx, py - ay - t * dy)
    }
}
