package pt.tut.core

import java.io.File
import java.time.LocalDateTime
import kotlin.test.*

/** Verificações com os horários oficiais incluídos na app (assets/tut_data.json). */
class RealDataTest {
    private val data = TransitData.parse(
        listOf("../app/src/main/assets/tut_data.json", "app/src/main/assets/tut_data.json").map(::File).first { it.exists() }.readText()
    )
    private val planner = Planner(data)

    @Test fun officialDataLoads() {
        assertFalse(data.isSample)
        assertEquals(setOf("794", "796", "797", "798", "799"), data.lines.values.map { it.shortName }.toSet())
        assertTrue(data.stops.size >= 25)
    }

    @Test fun azulEvery30MinOnWeekdays() {
        val d = planner.nextDepartures("TERM", DayType.WEEKDAY, 6 * 60, 1000).filter { data.lines[it.trip.lineId]?.shortName == "799" }
        assertEquals(30, d.size)
        assertEquals(6 * 60, d.first().time)
    }

    @Test fun catefica_to_hilariao_needs_transfer() {
        val js = planner.departAfter(listOf(StopAccess("CATEFICA", 0)), listOf(StopAccess("HILAR", 0)), DayType.WEEKDAY, 8 * 60)
        assertTrue(js.isNotEmpty())
        assertTrue(js.first().transfers == 1)
    }

    @Test fun parserUnderstandsTerminalAndHilariao() {
        val q = QuestionParser(data, emptyList()).parse("Do terminal para o Hilarião às 9h")
        assertEquals("TERM", (q.origin as PlaceRef.StopRef).stop.id)
        assertEquals("HILAR", (q.destination as PlaceRef.StopRef).stop.id)
        val q2 = QuestionParser(data, emptyList()).parse("quando passa o próximo para catefica")
        assertEquals("CATEFICA", (q2.destination as PlaceRef.StopRef).stop.id)
    }

    @Test fun realPositionsAreNotOverridden() {
        // posições do OpenStreetMap: uma correção antiga guardada no telemóvel não as estraga
        assertFalse(data.hasApproxStops)
        val moved = data.withStopPositions(mapOf("HILAR" to StopPosition(39.0, -9.0)))
        assertEquals(data.stops.getValue("HILAR").lat, moved.stops.getValue("HILAR").lat)
    }

    @Test fun stopsAreInTorresVedras() {
        assertTrue(data.stops.size >= 90)
        for (s in data.stops.values) {
            assertTrue(s.lat in 39.05..39.12 && s.lon in -9.30..-9.22, "${s.name} ${s.lat},${s.lon}")
        }
        // Paúl fica a poente do Terminal; Sarge a nascente
        assertTrue(data.stops.getValue("PAUL").lon < data.stops.getValue("TERM").lon)
        assertTrue(data.stops.getValue("SARGE").lon > data.stops.getValue("TERM").lon)
    }

    @Test fun legsFollowTheStreets() {
        val d = planner.nextDepartures("TERM", DayType.WEEKDAY, 8 * 60, 50).first { data.lines[it.trip.lineId]?.shortName == "799" }
        val hilar = d.trip.stopTimes.indexOfFirst { it.stopId == "HILAR" }
        val leg = Leg(d.trip, "TERM", "HILAR", d.trip.stopTimes[d.index].time, d.trip.stopTimes[hilar].time)
        val path = data.legPath(leg)
        assertTrue(path.size > data.legStops(leg).size, "usa o traçado real")
        assertEquals("HILAR", data.legStops(leg).last())
        // cada paragem do troço fica perto do traçado
        for (sid in data.legStops(leg)) {
            val s = data.stops.getValue(sid)
            assertTrue(path.minOf { Geo.distanceMeters(s.lat, s.lon, it.first, it.second) } < 120, s.name)
        }
    }

    @Test fun schoolArriveByWithRealData() {
        val casa = SavedPlace("casa", "Casa", "PAUL")
        val escola = SavedPlace("escola", "Escola", "ESMT")
        val a = Assistant(data).answer("Tenho de estar na escola às 14h", UserData(places = listOf(casa, escola)),
            null, null, DayType.WEEKDAY, 10 * 60)
        // sem localização e sem origem: pede localização
        assertTrue(a.journeys.isEmpty())
        val b = Assistant(data).answer("De casa para a escola, tenho de estar às 14h", UserData(places = listOf(casa, escola)),
            null, null, DayType.WEEKDAY, 10 * 60)
        assertTrue(b.journeys.isNotEmpty(), b.summary)
        assertTrue(b.journeys.all { it.arriveAt <= 14 * 60 })
        println(b.summary)
        val s = Suggester(data).suggest(UserData(places = listOf(casa, escola)),
            List(4) { Suggester.entry(LocalDateTime.of(2026, 11, 2 + it * 7, 12, 30), "PAUL", null, null, PlaceRef.Place(escola), RoutineMode.ARRIVE_BY, 14 * 60) },
            Suggester.Context(LocalDateTime.of(2026, 11, 30, 12, 20), null, null))
        assertEquals("Escola", s.first().destName)
        println(s.first().reason + " → " + s.first().answer.summary)
    }
}

class WalkingTest {
    private val data = TransitData.parse(
        listOf("../app/src/main/assets/tut_data.json", "app/src/main/assets/tut_data.json").map(::File).first { it.exists() }.readText()
    )
    private val planner = Planner(data)

    @Test fun walkLinksAreSymmetricAndShort() {
        for ((a, links) in planner.walkLinks) for (l in links) {
            assertTrue(planner.walkLinks.getValue(l.stopId).any { it.stopId == a })
            assertTrue(l.walkMin <= 8)
        }
    }

    @Test fun transferWalkRespectsTime() {
        val all = planner.allJourneys(data.stops.keys.take(6).map { StopAccess(it, 0) }, data.stops.keys.drop(10).map { StopAccess(it, 0) }, DayType.WEEKDAY)
        for (j in all.filter { it.transfers == 1 }) {
            val w = j.transferWalkMin.single()
            assertTrue(j.legs[1].departure >= j.legs[0].arrival + w, "$j")
            if (w > 0) assertNotEquals(j.legs[0].toStopId, j.legs[1].fromStopId)
        }
    }

    @Test fun walkOnlyOfferedForShortTrips() {
        val a = Assistant(data)
        val term = data.stops.getValue("TERM")
        val ans = a.answer("quando passa o próximo para a GNR", UserData(), term.lat, term.lon, DayType.WEEKDAY, 10 * 60)
        assertNotNull(ans.walkOnlyMin, ans.summary)
        assertTrue(ans.summary.contains("A pé"), ans.summary)
        println(ans.summary)
    }
}

class CatchTest {
    private val data = TransitData.parse(
        listOf("../app/src/main/assets/tut_data.json", "app/src/main/assets/tut_data.json").map(::File).first { it.exists() }.readText()
    )
    private val planner = Planner(data)
    private val term = data.stops.getValue("TERM")

    @Test fun atTheStop() {
        val p = CatchPlanner.plan(data, planner, term.lat, term.lon, "TERM", 10 * 60 + 30, 10 * 60, DayType.WEEKDAY)
        assertEquals(CatchPlan.Kind.AT_STOP, p.kind)
        assertTrue(p.summary.contains("30 min"), p.summary)
    }

    @Test fun shortWalk() {
        val p = CatchPlanner.plan(data, planner, term.lat, term.lon, "GNR", 10 * 60 + 15, 10 * 60, DayType.WEEKDAY)
        assertEquals(CatchPlan.Kind.WALK, p.kind)
        assertEquals(10 * 60 + 15 - p.walkMin - CatchPlanner.MARGIN_MIN, p.leaveBy)
        println(p.summary)
    }

    @Test fun farAwayUsesBusOrTooLate() {
        val paul = data.stops.getValue("CHAGAS")
        val arena = planner.nextDepartures("ARENA", DayType.WEEKDAY, 12 * 60, 1).first()
        val p = CatchPlanner.plan(data, planner, paul.lat, paul.lon, "ARENA", arena.time, 10 * 60, DayType.WEEKDAY)
        assertEquals(CatchPlan.Kind.BUS, p.kind, p.summary) // ~56 min a pé: propõe o autocarro
        assertTrue(p.leaveBy!! >= 10 * 60)
        if (p.kind == CatchPlan.Kind.BUS) assertTrue(p.journey!!.arrival < arena.time)
        println(p.summary)
        val late = CatchPlanner.plan(data, planner, paul.lat, paul.lon, "ARENA", arena.time, arena.time - 2, DayType.WEEKDAY)
        assertEquals(CatchPlan.Kind.TOO_LATE, late.kind)
    }
}

class MapTripTest {
    private val data = TransitData.parse(
        listOf("../app/src/main/assets/tut_data.json", "app/src/main/assets/tut_data.json").map(::File).first { it.exists() }.readText()
    )
    private val planner = Planner(data)
    private val chagas = data.stops.getValue("CHAGAS")
    private val esmt = data.stops.getValue("ESMT")

    @Test fun leaveNowGivesThreeFastest() {
        val r = MapTrip.plan(data, planner, chagas.lat, chagas.lon, 0.0, 0.0, "ESMT", null, DayType.WEEKDAY, 7 * 60)
        assertEquals(3, r.options.size, r.message)
        assertEquals(r.options.sortedBy { it.arriveAt }, r.options)
        assertTrue(r.options.all { it.leaveAt >= 7 * 60 })
    }

    /** O autocarro pode passar adiantado: a hora de sair conta com uns minutos de folga na paragem. */
    @Test fun leaveTimeKeepsAMarginBecauseTheBusMayBeEarly() {
        fun plan(now: Int, planned: Boolean = false) =
            MapTrip.plan(data, planner, chagas.lat, chagas.lon, 0.0, 0.0, "ESMT", null, DayType.WEEKDAY, now, planned = planned).options
        val j = plan(7 * 60).firstNotNullOf { it.journey }
        assertEquals(3, BOARD_MARGIN_MIN)
        assertEquals(j.departure - j.walkToStopMin, j.lastLeave)
        assertEquals(j.lastLeave - BOARD_MARGIN_MIN, j.leaveAt)
        // à justa (já dentro da folga): se é para sair agora ainda aparece, com a hora de sair = agora ("Sair já!")
        val tight = j.lastLeave - 1
        val same = { o: TripOption -> o.journey?.legs?.first()?.trip?.id == j.legs.first().trip.id && o.journey?.boardingStopId == j.boardingStopId }
        assertEquals(tight, plan(tight).first(same).leaveAt)
        // se é uma hora combinada para mais tarde ("Sair às…", a volta), só servem as opções com a folga inteira
        val later = plan(tight, planned = true)
        assertTrue(later.none(same))
        assertTrue(later.isNotEmpty() && later.all { o -> o.journey?.let { it.leaveAt >= tight } ?: true })
        // depois do limite já não aparece
        assertTrue(plan(j.lastLeave + 1).none(same))
    }

    @Test fun tappedPointUsesNearestStops() {
        // um ponto a ~100 m da Escola Madeira Torres
        val r = MapTrip.plan(data, planner, chagas.lat, chagas.lon, esmt.lat + 0.0009, esmt.lon, null, null, DayType.WEEKDAY, 7 * 60)
        assertTrue(r.options.isNotEmpty())
        assertNotNull(r.destStopId)
        assertTrue(Geo.distanceMeters(esmt.lat + 0.0009, esmt.lon, data.stops.getValue(r.destStopId!!).lat, data.stops.getValue(r.destStopId!!).lon) < 400)
    }

    @Test fun arriveByForLaterPlanning() {
        val r = MapTrip.plan(data, planner, chagas.lat, chagas.lon, 0.0, 0.0, "ESMT", 14 * 60, DayType.WEEKDAY, 0)
        assertTrue(r.options.isNotEmpty())
        assertTrue(r.options.all { it.arriveAt <= 14 * 60 })
        assertEquals(r.options.sortedByDescending { it.leaveAt }, r.options)
        val past = MapTrip.plan(data, planner, chagas.lat, chagas.lon, 0.0, 0.0, "ESMT", 9 * 60, DayType.WEEKDAY, 10 * 60)
        assertTrue(past.options.isEmpty()); assertNotNull(past.message)
    }

    @Test fun shortDistanceOffersWalking() {
        val term = data.stops.getValue("TERM"); val gnr = data.stops.getValue("GNR")
        val r = MapTrip.plan(data, planner, term.lat, term.lon, gnr.lat - 0.006, gnr.lon, null, null, DayType.WEEKDAY, 10 * 60)
        assertTrue(r.options.any { it.isWalk }, "$r")
    }

    @Test fun busesMoveAlongTheirRoute() {
        val buses = BusPositions.predict(data, DayType.WEEKDAY, (8 * 60 + 7) * 60 + 30)
        assertTrue(buses.isNotEmpty())
        for (b in buses) {
            assertTrue(b.lat in 39.05..39.12 && b.lon in -9.30..-9.22, "$b")
            assertTrue(b.nextTime * 60 >= (8 * 60 + 7) * 60)
        }
        // às 06:00:30 a primeira 799 acabou de sair do Terminal
        val early = BusPositions.predict(data, DayType.WEEKDAY, 6 * 3600 + 30).filter { data.lines[it.trip.lineId]?.shortName == "799" }
        assertEquals(1, early.size)
        val term = data.stops.getValue("TERM")
        assertTrue(Geo.distanceMeters(term.lat, term.lon, early[0].lat, early[0].lon) < 300)
    }

    /** Ida e volta: Hilarião → Arena de manhã e, para a volta, do Arena para o Hilarião a partir da hora indicada. */
    @Test fun roundTripSuggestsTheWayBackAfterTheChosenTime() {
        val home = data.stops.getValue("HILAR"); val arena = data.stops.getValue("ARENA")
        val go = MapTrip.plan(data, planner, home.lat, home.lon, arena.lat, arena.lon, "ARENA", null, DayType.WEEKDAY, 9 * 60)
        val out = go.options.first { !it.isWalk }
        val backAt = MapTrip.defaultReturn(out.arriveAt)
        assertTrue(backAt >= out.arriveAt + 60 && backAt % 15 == 0 && backAt < out.arriveAt + 76)
        assertEquals(23 * 60 + 45, MapTrip.defaultReturn(23 * 60 + 30))
        // a volta: do Arena para o ponto de partida (um ponto qualquer, não uma paragem), a sair a partir de backAt
        val back = MapTrip.plan(data, planner, arena.lat, arena.lon, home.lat, home.lon, null, null, DayType.WEEKDAY, backAt)
        assertTrue(back.options.isNotEmpty(), back.message)
        assertTrue(back.options.all { it.leaveAt >= backAt })
        val j = assertNotNull(back.options.first { !it.isWalk }.journey)
        assertTrue(Geo.distanceMeters(arena.lat, arena.lon, data.stops.getValue(j.boardingStopId).lat, data.stops.getValue(j.boardingStopId).lon) < 400)
        assertTrue(Geo.distanceMeters(home.lat, home.lon, data.stops.getValue(j.alightingStopId).lat, data.stops.getValue(j.alightingStopId).lon) < 800)
        // "Sair às 15:00": nada antes dessa hora
        val later = MapTrip.plan(data, planner, home.lat, home.lon, arena.lat, arena.lon, "ARENA", null, DayType.WEEKDAY, 15 * 60)
        assertTrue(later.options.isNotEmpty() && later.options.all { it.leaveAt >= 15 * 60 })
    }
}
