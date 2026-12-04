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
        assertEquals("TERM", js.first().legs[1].fromStopId)
    }

    @Test fun parserUnderstandsTerminalAndHilariao() {
        val q = QuestionParser(data, emptyList()).parse("Do terminal para o Hilarião às 9h")
        assertEquals("TERM", (q.origin as PlaceRef.StopRef).stop.id)
        assertEquals("HILAR", (q.destination as PlaceRef.StopRef).stop.id)
        val q2 = QuestionParser(data, emptyList()).parse("quando passa o próximo para catefica")
        assertEquals("CATEFICA", (q2.destination as PlaceRef.StopRef).stop.id)
    }

    @Test fun stopPositionOverride() {
        val moved = data.withStopPositions(mapOf("HILAR" to StopPosition(39.11, -9.27)))
        assertFalse(moved.stops.getValue("HILAR").approx)
        assertEquals(39.11, moved.stops.getValue("HILAR").lat)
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
        val ans = a.answer("quando passa o próximo para a escola são gonçalo", UserData(), term.lat, term.lon, DayType.WEEKDAY, 10 * 60)
        assertNotNull(ans.walkOnlyMin, ans.summary)
        assertTrue(ans.summary.contains("A pé"), ans.summary)
        println(ans.summary)
    }
}
