package pt.tut.core

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.*

/** Tempo real: a que volta corresponde uma previsão em direto e como o atraso se aplica (com os horários oficiais). */
class RealTimeTest {
    private val data = TransitData.parse(
        listOf("../app/src/main/assets/tut_data.json", "app/src/main/assets/tut_data.json").map(::File).first { it.exists() }.readText()
    )
    private val sat = DayType.SATURDAY
    private fun at(h: Int, m: Int) = LocalDateTime.of(2026, 12, 5, h, m).atZone(ZoneId.of("Europe/Lisbon")).toEpochSecond()
    private fun trip(line: String, start: Int) = data.trips.first {
        data.lines[it.lineId]?.shortName == line && it.dayType == sat && it.stopTimes.first().time == start
    }

    /** O que o motor oficial mostrou no sábado às 09:11 na paragem do Arena: 09:15 e 09:27 em direto, depois 11:10, 11:22… */
    private val seen = listOf(
        LiveObs("799", "ARENA", 9 * 60 + 15, back = 2, next = 11 * 60 + 10, vehicle = "264", lat = 39.093925, lon = -9.253149, atSec = at(9, 11)),
        LiveObs("799", "ARENA", 9 * 60 + 27, back = 1, next = 11 * 60 + 10, vehicle = "264", lat = 39.093925, lon = -9.253149, atSec = at(9, 11)),
    )

    @Test fun arenaIsPassedTwiceInEachRound() {
        val p = RealTime.passes(data, trip("799", 540).lineId, "ARENA", sat).map { it.second }
        assertTrue(p.containsAll(listOf(9 * 60 + 10, 9 * 60 + 22, 11 * 60 + 10, 11 * 60 + 22)), p.toString())
        // a chegada ao Terminal (fim da volta) não conta como passagem: o motor oficial só lista partidas
        assertEquals(listOf(540), RealTime.passes(data, trip("799", 540).lineId, "TERM", sat).map { it.second }.filter { it in 540..600 })
    }

    @Test fun livePredictionIsMatchedToTheRightRound() {
        val t = trip("799", 540)
        val a = assertNotNull(RealTime.match(data, sat, seen[0]))
        assertEquals(t.id, a.tripId); assertEquals(9 * 60 + 10, a.scheduled); assertEquals(5, a.delayMin)
        val b = assertNotNull(RealTime.match(data, sat, seen[1]))
        assertEquals(t.id, b.tripId); assertEquals(9 * 60 + 22, b.scheduled); assertEquals(5, b.delayMin)
    }

    /** Sábado 12:07, linha 797 em Sarge (o autocarro passa lá duas vezes por volta; a lista oficial só tem uma hora, 12:18). */
    @Test fun officialScheduledTimeGivesTheExactDelay() {
        val t = trip("797", 720)
        val withSched = LiveObs("797", "SARGELAREN", 12 * 60 + 21, back = 1, next = 14 * 60 + 18, vehicle = "264", atSec = at(12, 7), sched = 12 * 60 + 18)
        val a = assertNotNull(RealTime.match(data, sat, withSched))
        assertEquals(t.id, a.tripId); assertEquals(3, a.delayMin)
        // sem a hora oficial ainda se acerta na volta (o atraso pode falhar uns minutos)
        val b = assertNotNull(RealTime.match(data, sat, withSched.copy(sched = null)))
        assertEquals(t.id, b.tripId); assertTrue(Math.abs(b.delayMin - 3) <= 3, "atraso ${b.delayMin}")
        // Arena na 797, sem hora oficial: 12:31 previsto, horário 12:28
        val c = assertNotNull(RealTime.match(data, sat, LiveObs("797", "ARENA", 12 * 60 + 31, back = 1, next = 14 * 60 + 28, atSec = at(12, 7))))
        assertEquals(t.id, c.tripId); assertEquals(3, c.delayMin)
        // hora oficial que não bate com nenhuma passagem nossa: ignora
        assertNull(RealTime.match(data, sat, withSched.copy(sched = 13 * 60)))
    }

    /** Sábado 12:29–12:33, linha 797: o motor oficial perdeu o autocarro e passou a dizer "agora" em todas as paragens. */
    @Test fun predictionEqualToNowIsNotAPrediction() {
        val frozen = listOf(
            LiveObs("797", "ARENA", 12 * 60 + 29, back = 1, next = 14 * 60 + 28, vehicle = "264", lat = 39.09978, lon = -9.24976, atSec = at(12, 29)),
            LiveObs("797", "ARENA", 12 * 60 + 32, back = 1, next = 14 * 60 + 28, vehicle = "264", lat = 39.09978, lon = -9.24976, atSec = at(12, 33)),
        )
        assertEquals(0, RealTime.delays(data, sat, frozen, at(12, 33)).size)
        // uma previsão a sério (vista às 12:07: passa no Arena às 12:31) continua a valer
        val real = LiveObs("797", "ARENA", 12 * 60 + 31, back = 1, next = 14 * 60 + 28, vehicle = "264", atSec = at(12, 7))
        assertEquals(3, RealTime.delays(data, sat, frozen + real, at(12, 20))[trip("797", 720).id]?.delayMin)
    }

    /** Entre voltas o autocarro fica à vista, parado no Terminal, com a hora a que volta a sair. */
    @Test fun busWaitsAtTheTerminalBetweenRounds() {
        fun waiting(day: DayType, h: Int, m: Int, live: LiveDelays = LiveDelays.EMPTY) =
            BusPositions.waiting(data, day, (h * 60 + m) * 60, live).associate { data.lines[it.trip.lineId]!!.shortName to it }
        // sábado 13:02: a 797 e a 798 acabaram a volta das 12:00 e só voltam a sair às 14:00 e às 15:00
        val w = waiting(sat, 13, 2)
        assertEquals(14 * 60, w["797"]?.nextTime); assertEquals(15 * 60, w["798"]?.nextTime)
        assertTrue(w.values.all { it.waiting && it.nextStopId == "TERM" })
        // a 799, a 794 e a 796 saíram às 13:00: andam na rua, não estão paradas
        assertEquals(setOf("797", "798"), w.keys)
        assertEquals(setOf("794", "796", "799"), BusPositions.predict(data, sat, (13 * 60 + 2) * 60).map { data.lines[it.trip.lineId]!!.shortName }.toSet())
        // com 5 min de atraso visto em direto, o autocarro das 12:00 só fica parado às 12:45
        val late = LiveDelays(mapOf(trip("797", 720).id to TripDelay(trip("797", 720).id, 5, "ARENA", 748, 753, "264", null, null, at(12, 20))))
        assertNull(waiting(sat, 12, 42, late)["797"]); assertNotNull(waiting(sat, 12, 42)["797"]); assertNotNull(waiting(sat, 12, 46, late)["797"])
        // dia útil, 799 de meia em meia hora com dois autocarros: às 12:35 andam os dois, às 12:45 um espera pelas 13:00
        assertNull(waiting(DayType.WEEKDAY, 12, 35)["799"])
        assertEquals(13 * 60, waiting(DayType.WEEKDAY, 12, 45)["799"]?.nextTime)
        // antes da primeira volta só aparece 15 min antes; depois da última não há nada à espera
        assertNull(waiting(sat, 6, 30)["799"]); assertEquals(7 * 60, waiting(sat, 6, 50)["799"]?.nextTime)
        assertTrue(waiting(sat, 21, 0).isEmpty())
    }

    @Test fun lastBusOfTheDayHasNoNextTime() {
        val last = RealTime.passes(data, trip("799", 540).lineId, "ARENA", sat).last()
        val d = assertNotNull(RealTime.match(data, sat, LiveObs("799", "ARENA", last.second + 3, back = 1, next = null, atSec = at(20, 20))))
        assertEquals(last.first.id, d.tripId); assertEquals(3, d.delayMin)
    }

    @Test fun nonsenseIsIgnored() {
        assertNull(RealTime.match(data, sat, seen[0].copy(line = "123")))
        assertNull(RealTime.match(data, sat, seen[0].copy(stopId = "NAOEXISTE")))
        assertNull(RealTime.match(data, sat, seen[0].copy(next = 10 * 60)))            // hora de horário que não é nossa
        assertNull(RealTime.match(data, sat, seen[0].copy(eta = 11 * 60)))             // "atraso" de quase 2 horas
        assertNull(RealTime.match(data, sat, seen[0].copy(back = 9)))
    }

    @Test fun delayLastsUntilTheEndOfTheRoundOnly() {
        val t = trip("799", 540)
        val live = RealTime.delays(data, sat, seen, at(9, 12))
        assertEquals(5, live[t.id]?.delayMin)
        assertNull(live[trip("799", 660).id], "a volta seguinte volta ao horário")
        // ainda vale perto do fim da volta (chega ao Terminal às 09:40 + 5)…
        assertEquals(5, RealTime.delays(data, sat, seen, at(9, 44))[t.id]?.delayMin)
        // …e deixa de valer depois de a volta acabar
        assertEquals(0, RealTime.delays(data, sat, seen, at(9, 50)).size)
        // noutro tipo de dia não há essa viagem
        assertEquals(0, RealTime.delays(data, DayType.WEEKDAY, seen.map { it.copy(next = null) }, at(9, 12)).all.count { it.tripId == t.id })
    }

    @Test fun newestObservationWinsAndStaleOnesAreDropped() {
        val t = trip("799", 540)
        val later = LiveObs("799", "ARENA", 9 * 60 + 30, back = 1, next = 11 * 60 + 10, atSec = at(9, 20))
        assertEquals(8, RealTime.delays(data, sat, seen + later, at(9, 21))[t.id]?.delayMin)
        assertEquals(8, RealTime.delays(data, sat, listOf(later) + seen, at(9, 21))[t.id]?.delayMin)
        // uma previsão que já era passado quando foi vista não diz nada (acontece no Terminal depois de o autocarro sair)
        val past = LiveObs("799", "TERM", 9 * 60 + 10, back = 1, next = 11 * 60, atSec = at(9, 14))
        assertEquals(0, RealTime.delays(data, sat, listOf(past), at(9, 15)).size)
    }

    @Test fun lateBusIsDrawnWhereItShouldBeWithTheDelay() {
        val t = trip("799", 540)
        val live = RealTime.delays(data, sat, seen, at(9, 12))
        val nowSec = (9 * 60 + 20) * 60
        val plain = BusPositions.predict(data, sat, nowSec).first { it.trip.id == t.id }
        val late = BusPositions.predict(data, sat, nowSec, live, at(9, 20)).first { it.trip.id == t.id }
        assertNull(plain.delayMin); assertEquals(5, late.delayMin); assertFalse(late.gps)
        // com 5 min de atraso está onde o horário o punha às 09:15
        val earlier = BusPositions.predict(data, sat, (9 * 60 + 15) * 60).first { it.trip.id == t.id }
        assertEquals(earlier.lat, late.lat, 1e-9); assertEquals(earlier.lon, late.lon, 1e-9)
        assertEquals(earlier.nextTime + 5, late.nextTime)
        // visto há instantes: usa o GPS do autocarro
        val fresh = BusPositions.predict(data, sat, (9 * 60 + 11) * 60 + 30, live, at(9, 11) + 30).first { it.trip.id == t.id }
        assertTrue(fresh.gps); assertEquals(39.093925, fresh.lat, 1e-9)
        // a volta acaba 5 min mais tarde: às 09:42 ainda anda na rua
        assertTrue(BusPositions.predict(data, sat, (9 * 60 + 42) * 60).none { it.trip.id == t.id })
        assertTrue(BusPositions.predict(data, sat, (9 * 60 + 42) * 60, live, at(9, 42)).any { it.trip.id == t.id })
    }

    @Test fun noShowWaitsForTheLiveDelay() {
        val m = ActiveMission("Arena", "ARENA", "TERM", 9 * 60 + 10, 9 * 60 + 40, lineIds = listOf("L799"), stopIds = emptyList(), transfers = 0, epochDay = 0)
        assertEquals(9 * 60 + 20, Game.noShowFrom(m))
        assertEquals(9 * 60 + 25, Game.noShowFrom(m, 5))
        assertEquals(9 * 60 + 20, Game.noShowFrom(m, -2))
    }

    @Test fun backendParsesTheLiveReply() {
        val reply = """{"enabled":true,"at":1796461860,"mapped":true,"ok":true,
            "live":[{"eta":555,"back":2,"next":670,"vehicle":"264","lat":39.093925,"lon":-9.253149}],"planned":[670,682],
            "recent":[{"line":"799","stop":"ARENA","eta":555,"sched":550,"back":2,"next":670,"vehicle":"264","lat":39.093925,"lon":-9.253149,"at":1796461800},
                      {"line":"799","stop":"HILAR","eta":560,"back":1,"next":null,"vehicle":null,"lat":null,"lon":null,"at":1796461700}]}"""
        var sent: Pair<String, String?>? = null
        val b = Backend("https://x.supabase.co", "key", "2.10") { m, url, _, body -> sent = "$m $url" to body; HttpResult(200, reply) }
        val s = OnlineSession("u1", "tok", "ref", expiresAtSec = 10_000, nickname = "Lucas", joined = true)
        val r = b.live(s, "799", "ARENA")
        assertEquals("POST https://x.supabase.co/rest/v1/rpc/rt_live", sent?.first)
        assertEquals("""{"p_line":"799","p_stop":"ARENA"}""", sent?.second)
        assertTrue(r.enabled); assertEquals(3, r.observations.size)
        assertEquals(LiveObs("799", "ARENA", 555, 2, 670, "264", 39.093925, -9.253149, 1796461800, sched = 550), r.observations[0])
        assertEquals(LiveObs("799", "HILAR", 560, 1, null, null, null, null, 1796461700), r.observations[1])
        assertEquals(1796461860, r.observations[2].atSec)
        // sem paragem: só pede o que foi visto há pouco; desligado no servidor: lista vazia
        val off = Backend("https://x.supabase.co", "key", "2.10") { _, _, _, body -> sent = "" to body; HttpResult(200, """{"enabled":false,"at":1,"live":[],"recent":[]}""") }
        val r2 = off.live(s, null, null)
        assertEquals("{}", sent?.second); assertFalse(r2.enabled); assertTrue(r2.observations.isEmpty())
    }
}
