package pt.tut.core

import java.io.File
import java.time.LocalDate
import kotlin.test.*

class GameTest {
    private val data = TransitData.parse(
        listOf("src/test/resources/sample_data.json", "core/src/test/resources/sample_data.json").map(::File).first { it.exists() }.readText()
    )
    private val planner = Planner(data)
    private val today = LocalDate.of(2026, 12, 2) // quarta

    private fun journey() = planner.departAfter(listOf(StopAccess("CATE", 0)), listOf(StopAccess("VARA", 0)), DayType.WEEKDAY, 8 * 60).first()

    @Test fun levels() {
        assertEquals(1, Game.level(0).level)
        assertEquals("Novato", Game.level(0).title)
        assertEquals(2, Game.level(150).level)
        assertEquals(3, Game.level(150 + 250).level)
        assertEquals("Passageiro", Game.level(150 + 250).title)
    }

    @Test fun fullVerifiedMission() {
        val j = journey()
        var s = Game.startMission(GameState(), j, "Varatojo", null, today)
        val board = data.stops.getValue(j.boardingStopId)
        val ci = Game.checkIn(s, data, j.departure - 3, board.lat, board.lon)
        assertIs<CheckResult.Ok>(ci); assertEquals(35, ci.xp)
        s = ci.state
        val dest = data.stops.getValue(j.alightingStopId)
        val out = Game.complete(s, data, today, j.arrival + 1, dest.lat, dest.lon, birthday = false)!!
        assertTrue(out.verified)
        assertNull(out.state.active)
        assertTrue(out.newAchievements.any { it.id == "first" })
        assertTrue(out.newAchievements.any { it.id == "transfer" })
        assertTrue(out.breakdown.any { it.label.startsWith("Linha nova") })
        assertEquals(out.state.xp, 35 + out.xpGained)
        println(out.breakdown.joinToString { "${it.label} +${it.xp}" })
    }

    @Test fun tooFarAndUnverified() {
        val j = journey()
        val s = Game.startMission(GameState(), j, "Varatojo", null, today)
        val far = data.stops.getValue("ESMT")
        assertIs<CheckResult.TooFar>(Game.checkIn(s, data, j.departure - 3, far.lat, far.lon))
        val out = Game.complete(s, data, today, j.arrival, null, null, birthday = false)!!
        assertFalse(out.verified)
        assertEquals(25, out.xpGained - out.completedChallenges.sumOf { it.xp })
        assertTrue(out.state.visitedStops.isEmpty())
    }

    @Test fun birthdayDoublesXp() {
        val j = journey()
        val s = Game.startMission(GameState(), j, "Varatojo", null, today)
        val dest = data.stops.getValue(j.alightingStopId)
        val normal = Game.complete(s, data, today, j.arrival, dest.lat, dest.lon, false)!!
        val bday = Game.complete(s, data, today, j.arrival, dest.lat, dest.lon, true)!!
        assertTrue(bday.newAchievements.any { it.id == "birthday" })
        assertTrue(bday.xpGained > normal.xpGained)
    }

    @Test fun streakSkipsWeekends() {
        // seg 30/11, sex 27/11, qui 26/11 -> série de 3 (fim de semana não quebra)
        val days = listOf(LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 30))
        val s = GameState(missions = days.map { CompletedMission(it.toEpochDay(), it.dayOfWeek.value, 480, listOf("L1"), listOf("TERM"), 0, true, true, 50) })
        assertEquals(3, Game.streak(s, LocalDate.of(2026, 12, 1)))  // terça, ainda sem missão hoje
        assertEquals(0, Game.streak(s, LocalDate.of(2026, 12, 3)))  // quinta: falhou terça e quarta
    }

    @Test fun weeklyChallengesStableWithinWeek() {
        val a = Game.weeklyChallenges(GameState(), data, LocalDate.of(2026, 11, 30)).map { it.id }
        val b = Game.weeklyChallenges(GameState(), data, LocalDate.of(2026, 12, 4)).map { it.id }
        assertEquals(3, a.size); assertEquals(a, b)
    }

    @Test fun profileBirthday() {
        val p = Profile("Teste", "2011-01-22", true)
        assertTrue(p.isBirthday(LocalDate.of(2027, 1, 22)))
        assertEquals(16, p.age(LocalDate.of(2027, 1, 22)))
        assertFalse(p.isBirthday(LocalDate.of(2027, 1, 21)))
    }
}

class ReportTest {
    private val data = TransitData.parse(
        listOf("../app/src/main/assets/tut_data.json", "app/src/main/assets/tut_data.json").map(::File).first { it.exists() }.readText()
    )
    private val planner = Planner(data)
    private val today = java.time.LocalDate.of(2026, 12, 2)

    private fun mission(): Pair<GameState, Journey> {
        val j = planner.departAfter(listOf(StopAccess("TERM", 0)), listOf(StopAccess("HILAR", 0)), DayType.WEEKDAY, 8 * 60).first()
        return Game.startMission(GameState(), j, "Hilarião", null, today) to j
    }

    @Test fun boardAndAlightRecordDelaysAndGiveBonus() {
        val (s0, j) = mission()
        val term = data.stops.getValue(j.boardingStopId); val dest = data.stops.getValue(j.alightingStopId)
        val b = Game.board(s0, data, j.departure + 3, term.lat, term.lon, 10, 0)
        assertTrue(b is CheckResult.Ok, "$b")
        b as CheckResult.Ok
        assertEquals(Game.XP_BOARD, b.xp)
        assertTrue(b.message.contains("3 min de atraso"), b.message)
        assertEquals(3, b.state.reports.single().delayMin)
        val out = Game.alight(b.state, data, today, j.arrival + 4, dest.lat, dest.lon, 10, 0, false)!!
        assertTrue(out.verified)
        assertEquals(2, out.state.reports.size)
        assertEquals(ReportKind.ALIGHT, out.state.reports.last().kind)
        assertEquals(4, out.state.reports.last().delayMin)
        assertTrue(out.breakdown.any { it.label.startsWith("Viagem verificada") })
        assertNull(out.state.active)
        assertEquals(1, Game.verifiedTrips(out.state.reports))
        val stats = DelayStats.byLine(out.state.reports)
        assertTrue(stats.isNotEmpty())
        assertTrue(DelayStats.toCsv(out.state.reports, data).lines().size >= 3)
    }

    @Test fun boardNeedsGpsAtTheStop() {
        val (s0, j) = mission()
        val far = data.stops.getValue("HILAR")
        val r = Game.board(s0, data, j.departure, far.lat, far.lon, 10, 0)
        assertTrue(r is CheckResult.TooFar)
        val early = Game.board(s0, data, j.departure - 30, far.lat, far.lon, 10, 0)
        assertTrue(early is CheckResult.Late)
    }

    @Test fun noShowOnlyAfterTenMinutesAtTheStop() {
        val (s0, j) = mission()
        val term = data.stops.getValue(j.boardingStopId)
        assertTrue(Game.noShow(s0, data, j.departure + 5, term.lat, term.lon, 10, 0) is CheckResult.Late)
        val r = Game.noShow(s0, data, j.departure + 12, term.lat, term.lon, 10, 0) as CheckResult.Ok
        assertEquals(ReportKind.NO_SHOW, r.state.reports.single().kind)
        assertNull(r.state.active)
    }

    @Test fun alightWithoutGpsGivesNoReport() {
        val (s0, j) = mission()
        val out = Game.alight(s0, data, today, j.arrival, null, null, null, 0, false)!!
        assertTrue(out.state.reports.isEmpty())
        assertFalse(out.verified)
    }
}
