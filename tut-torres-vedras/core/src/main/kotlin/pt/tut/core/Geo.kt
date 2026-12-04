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
}
