package pt.tut.core

import java.io.File
import kotlin.test.*

/** Percursos a pé pelas ruas (assets/walk_graph.bin, gerado do OpenStreetMap). */
class WalkGraphTest {
    private fun asset(name: String) = listOf("../app/src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }
    private val data = TransitData.parse(asset("tut_data.json").readText())
    private val walk = WalkGraph.fromBytes(asset("walk_graph.bin").readBytes())
    private val planner = Planner(data, walk = walk)
    private fun stop(id: String) = data.stops.getValue(id)

    @Test fun graphLoads() { assertTrue(walk.nodeCount > 5000) }

    @Test fun routeFollowsStreetsAndIsLongerThanStraightLine() {
        val a = stop("JARDINSDEA"); val b = stop("ZONACOMERC")
        val r = assertNotNull(walk.route(a.lat, a.lon, b.lat, b.lon))
        val straight = Geo.distanceMeters(a.lat, a.lon, b.lat, b.lon)
        assertTrue(r.points.size > 4, "o percurso deve ter curvas")
        assertTrue(r.meters > straight * 1.1, "pelas ruas ${r.meters} vs linha reta $straight")
        // o percurso começa e acaba nos pontos pedidos
        assertEquals(a.lat to a.lon, r.points.first()); assertEquals(b.lat to b.lon, r.points.last())
    }

    @Test fun fromJardinsDeArenesTheBusIsTakenAtArenaShopping() {
        // caso real: junto aos Jardins de Arenes, a Zona Comercial parece mais perto em linha reta mas fica do outro lado
        // do campo; pelas ruas a paragem mais perto da Linha Azul é o Arena Shopping
        val me = stop("JARDINSDEA")
        val ra = assertNotNull(walk.route(me.lat, me.lon, stop("ARENA").lat, stop("ARENA").lon)).meters
        val rz = assertNotNull(walk.route(me.lat, me.lon, stop("ZONACOMERC").lat, stop("ZONACOMERC").lon)).meters
        println("Jardins de Arenes -> Arena $ra m, -> Zona Comercial $rz m")
        assertTrue(ra < rz, "Arena $ra m, Zona Comercial $rz m")
        val dest = stop("GRACA")
        val res = MapTrip.plan(data, planner, me.lat + 0.0003, me.lon - 0.0003, dest.lat, dest.lon, "GRACA", null, DayType.WEEKDAY, 20 * 60 + 40)
        val bus = res.options.mapNotNull { it.journey }.filter { it.legs.size == 1 && data.lines[it.legs[0].trip.lineId]?.shortName == "799" }
        assertTrue(bus.isNotEmpty())
        assertEquals("ARENA", bus.first().boardingStopId)
    }

    @Test fun walkingTimeUsesStreets() {
        val a = stop("JARDINSDEA"); val b = stop("ZONACOMERC")
        assertTrue(planner.walkMinutes(a.lat, a.lon, b.lat, b.lon) >= Geo.walkMinutesOnStreets(Geo.distanceMeters(a.lat, a.lon, b.lat, b.lon) * 1.1))
    }
}
