package pt.tut.core

import java.io.File
import java.time.LocalDateTime
import kotlin.test.*

class SuggesterTest {
    private val data = TransitData.parse(
        listOf("src/test/resources/sample_data.json", "core/src/test/resources/sample_data.json").map(::File).first { it.exists() }.readText()
    )
    private val casa = SavedPlace("casa", "Casa", "CATE", 39.0822, -9.2472)
    private val escola = SavedPlace("escola", "Escola", "ESMT")
    private val user = UserData(places = listOf(casa, escola))
    private val term = data.stops.getValue("TERM")

    /** Últimas 4 semanas: às segundas ~12:50 em casa pede "estar na escola às 14h"; às 17:30 na escola pede "próximo para casa". */
    private fun history(): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        val monday = LocalDateTime.of(2026, 11, 30, 12, 50) // segunda
        for (w in 1..4) {
            val d = monday.minusWeeks(w.toLong())
            out += Suggester.entry(d, "CATE", casa.lat, casa.lon, PlaceRef.Place(escola), RoutineMode.ARRIVE_BY, 14 * 60)
            val s = d.withHour(17).withMinute(30)
            val esmt = data.stops.getValue("ESMT")
            out += Suggester.entry(s, "ESMT", esmt.lat, esmt.lon, PlaceRef.Place(casa), RoutineMode.NEXT, null)
        }
        return out
    }

    @Test fun suggestsSchoolOnMondayAtLunchtimeFromHome() {
        val now = LocalDateTime.of(2026, 11, 30, 12, 45)
        val s = Suggester(data).suggest(user, history(), Suggester.Context(now, casa.lat, casa.lon))
        assertTrue(s.isNotEmpty())
        val top = s.first()
        assertEquals("Escola", top.destName)
        assertEquals(RoutineMode.ARRIVE_BY, top.mode)
        assertEquals(14 * 60, top.targetTime)
        assertTrue(top.confident)
        assertTrue(top.journey!!.arriveAt <= 14 * 60)
        assertTrue(top.journey!!.leaveAt >= 12 * 60 + 45)
        println(top.reason + " → " + top.answer.summary)
    }

    @Test fun suggestsHomeInTheAfternoonAtSchool() {
        val now = LocalDateTime.of(2026, 11, 30, 17, 35)
        val esmt = data.stops.getValue("ESMT")
        val s = Suggester(data).suggest(user, history(), Suggester.Context(now, esmt.lat, esmt.lon))
        assertEquals("Casa", s.first().destName)
        println(s.first().reason + " → " + s.first().answer.summary)
    }

    @Test fun worksWithoutLocationUsingLearnedOrigin() {
        val now = LocalDateTime.of(2026, 11, 30, 12, 40)
        val s = Suggester(data).suggest(user, history(), Suggester.Context(now, null, null))
        assertEquals("Escola", s.first().destName)
        assertEquals("CATE", s.first().originStopId)
    }

    @Test fun noSuggestionAtNightOrWhenAlreadyThere() {
        val night = LocalDateTime.of(2026, 11, 30, 3, 0)
        assertTrue(Suggester(data).suggest(user, history(), Suggester.Context(night, term.lat, term.lon)).isEmpty())
        val esmt = data.stops.getValue("ESMT")
        val atSchool = LocalDateTime.of(2026, 11, 30, 12, 45)
        val s = Suggester(data).suggest(user, history(), Suggester.Context(atSchool, esmt.lat, esmt.lon))
        assertTrue(s.none { it.destName == "Escola" })
    }

    @Test fun routineActsAsPriorWithoutHistory() {
        val r = Routine("r", "Escola", originStopId = "CATE", destinationPlaceId = "escola", mode = RoutineMode.ARRIVE_BY, time = 8 * 60 + 30)
        val now = LocalDateTime.of(2026, 12, 2, 7, 30)
        val s = Suggester(data).suggest(user.copy(routines = listOf(r)), emptyList(), Suggester.Context(now, null, null))
        assertEquals("Escola", s.first().destName)
        assertFalse(s.first().confident)
    }
}
