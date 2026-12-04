package pt.tut.core

import java.io.File
import java.time.LocalDate
import kotlin.test.*

class CoreTest {
    private val data: TransitData by lazy {
        val f = listOf("src/test/resources/sample_data.json", "core/src/test/resources/sample_data.json")
            .map(::File).first { it.exists() }
        TransitData.parse(f.readText())
    }
    private val planner by lazy { Planner(data) }
    private val casa = SavedPlace("casa", "Casa", "CATE", aliases = listOf("lar"))
    private val escola = SavedPlace("escola", "Escola", "ESMT")
    private val user = UserData(places = listOf(casa, escola))

    @Test fun loadsSampleData() {
        assertTrue(data.isSample)
        assertTrue(data.stops.size >= 10)
        assertTrue(data.trips.isNotEmpty())
    }

    @Test fun calendar() {
        assertEquals(DayType.SUNDAY_HOLIDAY, ServiceCalendar.dayType(LocalDate.of(2026, 12, 25)))
        assertEquals(DayType.SUNDAY_HOLIDAY, ServiceCalendar.dayType(LocalDate.of(2026, 11, 11))) // feriado municipal
        assertEquals(LocalDate.of(2026, 4, 5), ServiceCalendar.easter(2026))
        assertEquals(DayType.SUNDAY_HOLIDAY, ServiceCalendar.dayType(LocalDate.of(2026, 4, 3)))  // Sexta-feira Santa
        assertEquals(DayType.WEEKDAY, ServiceCalendar.dayType(LocalDate.of(2026, 12, 3)))
        assertEquals(DayType.SATURDAY, ServiceCalendar.dayType(LocalDate.of(2026, 12, 5)))
    }

    @Test fun timeParsing() {
        fun p(s: String) = QuestionParser.parseTimeIn(TextNorm.normalize(s))
        assertEquals(14 * 60, p("às 14h"))
        assertEquals(14 * 60 + 30, p("as 14:30"))
        assertEquals(9 * 60 + 5, p("às 9h05"))
        assertEquals(8 * 60, p("antes das 8"))
        assertEquals(12 * 60, p("ao meio-dia"))
        assertNull(p("quando passa o próximo"))
    }

    @Test fun nextDepartures() {
        val d = planner.nextDepartures("TERM", DayType.WEEKDAY, 8 * 60, 5)
        assertEquals(5, d.size)
        assertTrue(d.all { it.time >= 8 * 60 })
        assertEquals(d.sortedBy { it.time }, d)
    }

    @Test fun arriveByGivesThreeAlternativesBeforeDeadline() {
        val js = planner.arriveBy(listOf(StopAccess("TERM", 2)), listOf(StopAccess("ESMT", 0)), DayType.WEEKDAY, 14 * 60)
        assertEquals(3, js.size)
        assertTrue(js.all { it.arriveAt <= 14 * 60 })
        assertEquals(js.sortedByDescending { it.leaveAt }, js)
        assertTrue(js.first().arriveAt >= 13 * 60 + 30, "a primeira opção deve ser a mais tardia possível")
    }

    @Test fun transferFoundWhenNoDirectLine() {
        // Catefica (L4) -> Varatojo (L3): obriga a mudar no Terminal
        val js = planner.departAfter(listOf(StopAccess("CATE", 0)), listOf(StopAccess("VARA", 0)), DayType.WEEKDAY, 8 * 60)
        assertTrue(js.isNotEmpty())
        assertTrue(js.all { it.transfers == 1 })
        val j = js.first()
        assertTrue(j.legs[1].departure - j.legs[0].arrival >= 3)
    }

    @Test fun parserArriveByWithPlace() {
        val q = QuestionParser(data, user.places)
            .parse("Tenho de estar na escola às 14h, a que horas tenho de estar na estação?")
        assertEquals(Intent.ARRIVE_BY, q.intent)
        assertEquals(14 * 60, q.time)
        assertEquals("escola", (q.destination as PlaceRef.Place).place.id)
        assertNull(q.origin)
    }

    @Test fun parserNextHome() {
        val q = QuestionParser(data, user.places).parse("Para casa, quando passa o próximo?")
        assertEquals(Intent.NEXT, q.intent)
        assertEquals("casa", (q.destination as PlaceRef.Place).place.id)
    }

    @Test fun parserOriginAndDestinationStops() {
        val q = QuestionParser(data, user.places).parse("Do hospital para o Varatojo às 9:30")
        assertEquals("HOSP", (q.origin as PlaceRef.StopRef).stop.id)
        assertEquals("VARA", (q.destination as PlaceRef.StopRef).stop.id)
        assertEquals(9 * 60 + 30, q.time)
    }

    @Test fun parserStationAsDestination() {
        val q = QuestionParser(data, user.places).parse("quero ir para a estação ferroviária")
        assertEquals("CP", (q.destination as PlaceRef.StopRef).stop.id)
    }

    @Test fun assistantEndToEnd() {
        val a = Assistant(data)
        val term = data.stops.getValue("TERM")
        val ans = a.answer("Tenho de estar na escola às 14h, a que horas tenho de estar na estação?",
            user, term.lat, term.lon, DayType.WEEKDAY, 10 * 60)
        assertEquals(3, ans.journeys.size, ans.summary)
        assertTrue(ans.summary.contains("Alternativas"), ans.summary)

        val next = a.answer("para casa quando passa o próximo", user, term.lat, term.lon, DayType.WEEKDAY, 10 * 60)
        assertTrue(next.journeys.isNotEmpty(), next.summary)
        assertTrue(next.journeys.first().departure >= 10 * 60 - next.journeys.first().walkToStopMin)
        println(ans.summary); println(next.summary)
    }

    @Test fun routine() {
        val a = Assistant(data)
        val r = Routine("r1", "Escola", originStopId = "CATE", destinationPlaceId = "escola", mode = RoutineMode.ARRIVE_BY, time = 8 * 60 + 30)
        val ans = a.runRoutine(r, user, null, null, DayType.WEEKDAY, 7 * 60)
        assertTrue(ans.journeys.isNotEmpty(), ans.summary)
        assertTrue(ans.journeys.all { it.arriveAt <= 8 * 60 + 30 })
    }
}
