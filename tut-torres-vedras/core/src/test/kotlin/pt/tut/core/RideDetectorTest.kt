package pt.tut.core

import java.io.File
import kotlin.test.*

/** Entrada e saída do autocarro detetadas pelo GPS (sem botões). */
class RideDetectorTest {
    private val data = TransitData.parse(
        listOf("../app/src/main/assets/tut_data.json", "app/src/main/assets/tut_data.json").map(::File).first { it.exists() }.readText()
    )
    private val planner = Planner(data)
    private val today = java.time.LocalDate.of(2026, 12, 2)
    private val j = planner.departAfter(listOf(StopAccess("TERM", 0)), listOf(StopAccess("HILAR", 0)), DayType.WEEKDAY, 8 * 60)
        .first { it.legs.size == 1 }
    private val path = data.legPath(j.legs.single())
    private val board = data.stops.getValue(j.boardingStopId)
    private val dest = data.stops.getValue(j.alightingStopId)
    private val t0 = 1_800_000_000L - (1_800_000_000L % 86400) + j.departure * 60L - 3600 // epoch qualquer, alinhado com a hora

    private class Sim(var s: GameState, val events: MutableList<RideEvent> = mutableListOf())

    private fun Sim.fix(lat: Double, lon: Double, sec: Long, speed: Float?, acc: Float = 10f) {
        val min = j.departure + ((sec - (t0 + 3600)) / 60).toInt()
        val u = RideDetector.update(s, data, Fix(lat, lon, acc, speed, sec, min), today, birthday = false)
        s = u.state; u.event?.let { events += it }
    }

    private fun start() = Sim(Game.startMission(GameState(), j, "Hilarião", null, today))
    private val dep = t0 + 3600 // hora do autocarro em epoch

    /** Viagem pelo percurso da linha, de [from] a [to] (frações), uma posição a cada 10 s. */
    private fun Sim.ride(fromSec: Long, seconds: Int, from: Double = 0.0, to: Double = 1.0, speed: Float = 8f): Long {
        var t = fromSec
        val steps = seconds / 10
        for (i in 1..steps) {
            t += 10
            val (la, lo) = BusPositions.along(path, from + (to - from) * i / steps)
            fix(la, lo, t, speed)
        }
        return t
    }

    @Test fun boardAndAlightAreDetected() {
        val sim = start()
        // chega à paragem 3 min antes e espera
        for (k in 0..18) sim.fix(board.lat + 0.0001, board.lon, dep - 180 + k * 10L, 0.3f)
        assertTrue(sim.s.active!!.checkedIn)
        // o autocarro parte 2 min atrasado
        var t = dep + 120
        sim.fix(board.lat, board.lon, t, 0.5f)
        t = sim.ride(t, 600)
        val boarded = sim.events.filterIsInstance<RideEvent.Boarded>().single()
        assertTrue(boarded.message.contains("2 min de atraso"), boarded.message)
        // para no destino e sai
        for (k in 1..6) sim.fix(dest.lat, dest.lon + 0.0001, t + k * 10L, 0.4f)
        val arrived = sim.events.filterIsInstance<RideEvent.Arrived>().single()
        assertTrue(arrived.outcome.verified)
        assertNull(sim.s.active)
        assertEquals(listOf(ReportKind.BOARD, ReportKind.ALIGHT), sim.s.reports.map { it.kind })
        assertEquals(1, Game.verifiedTrips(sim.s.reports))
        assertTrue(arrived.outcome.xpGained > 50)
    }

    @Test fun stopPassTimesAreMeasuredAlongTheRide() {
        val sim = start()
        for (k in 0..6) sim.fix(board.lat, board.lon, dep - 60 + k * 10L, 0.2f)
        val t = sim.ride(dep, 600)          // 10 min de viagem a velocidade constante
        for (k in 1..6) sim.fix(dest.lat, dest.lon + 0.0001, t + k * 10L, 0.4f)
        assertNull(sim.s.active)
        val passes = sim.s.passes
        val leg = data.legStops(j.legs.single())
        // todas as paragens do troço ficam medidas, por ordem, com horas crescentes
        assertEquals(leg, passes.map { it.stopId })
        assertEquals(passes.map { it.seq }, passes.map { it.seq }.sorted())
        assertNotNull(passes.first().depSec); assertNull(passes.first().arrSec)
        assertNotNull(passes.last().arrSec)
        val times = passes.flatMap { listOfNotNull(it.arrSec, it.depSec) }
        assertEquals(times, times.sorted(), "as horas têm de ser crescentes: $times")
        // partida perto da hora simulada e viagem de ~10 min
        val dep0 = passes.first().depSec!!
        assertTrue(kotlin.math.abs(dep0 - j.departure * 60) <= 20, "partida $dep0 vs ${j.departure * 60}")
        assertTrue(passes.last().arrSec!! - dep0 in 540..620, "duração ${passes.last().arrSec!! - dep0}")
        assertTrue(passes.all { it.rideId == passes.first().rideId && it.rideId.isNotBlank() })
        assertEquals(passes.first().rideId, sim.s.reports.first().rideId)
    }

    @Test fun occupancyOnlyAfterBoardingAndOncePerRide() {
        val sim = start()
        assertTrue(Game.reportOccupancy(sim.s, 2) is CheckResult.Late)
        for (k in 0..6) sim.fix(board.lat, board.lon, dep - 60 + k * 10L, 0.2f)
        sim.ride(dep, 120, 0.0, 0.2)
        val r = Game.reportOccupancy(sim.s, 3) as CheckResult.Ok
        assertEquals(Game.XP_OCCUPANCY, r.xp)
        assertEquals(3, r.state.occupancy.single().level)
        assertEquals(0, (Game.reportOccupancy(r.state, 4) as CheckResult.Ok).xp)
    }

    @Test fun noBoardingWithoutBeingAtTheStop() {
        val sim = start()
        sim.ride(dep, 600)
        assertNull(sim.s.active!!.boardedAt)
        assertTrue(sim.events.none { it is RideEvent.Boarded })
    }

    @Test fun walkingAwayFromTheStopIsNotBoarding() {
        val sim = start()
        for (k in 0..6) sim.fix(board.lat, board.lon, dep - 60 + k * 10L, 0.2f)
        sim.ride(dep + 10, 300, 0.0, 0.1, speed = 1.3f)
        assertNull(sim.s.active!!.boardedAt)
    }

    @Test fun reachingTheDestinationOnFootGivesNothing() {
        val sim = start()
        for (k in 0..10) sim.fix(dest.lat, dest.lon, dep + 1200 + k * 10L, 0.5f)
        assertNotNull(sim.s.active)
        assertEquals(0, sim.s.xp)
    }

    @Test fun passingThroughTheDestinationWithoutStoppingDoesNotAlight() {
        val sim = start()
        for (k in 0..6) sim.fix(board.lat, board.lon, dep - 60 + k * 10L, 0.2f)
        val t = sim.ride(dep, 600)
        assertNotNull(sim.s.active!!.boardedAt)
        // passa pela paragem a 30 km/h e segue
        sim.fix(dest.lat, dest.lon, t + 10, 8f)
        sim.fix(dest.lat + 0.006, dest.lon, t + 80, 9f)
        assertNotNull(sim.s.active)
        assertTrue(sim.events.none { it is RideEvent.Arrived })
    }

    @Test fun inaccurateFixesAreIgnored() {
        val sim = start()
        sim.fix(board.lat, board.lon, dep - 60, 0f, acc = 300f)
        assertFalse(sim.s.active!!.checkedIn)
    }
}
