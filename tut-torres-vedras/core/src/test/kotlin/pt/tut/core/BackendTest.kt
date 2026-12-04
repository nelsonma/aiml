package pt.tut.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackendTest {
    private class Fake(val reply: (String, String, String?) -> HttpResult) : HttpTransport {
        val calls = ArrayList<Triple<String, Map<String, String>, String?>>()
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResult {
            calls += Triple("$method $url", headers, body); return reply(method, url, body)
        }
    }

    private val today = LocalDate.of(2026, 12, 4) // sexta-feira
    private val day = today.toEpochDay()
    private val ride = UUID.randomUUID().toString()
    private val session = OnlineSession("u1", "tok", "ref", expiresAtSec = 10_000, nickname = "Lucas", joined = true)

    private fun game() = GameState(
        xp = 250, xpSynced = 20,
        reports = listOf(
            TimeReport(day, ReportKind.BOARD, "L1", "T1", "A", 480, 482, true, 8, 0, rideId = ride),
            TimeReport(day - 20, ReportKind.BOARD, "L1", "T0", "A", 480, 482, true, 8, 0, rideId = ""),          // antigo: não segue
            TimeReport(day, ReportKind.ALIGHT, "L1", "T1", "C", 495, 497, true, 8, 0, rideId = ride, uploaded = true),
        ),
        passes = listOf(StopPass(ride, day, "L1", "T1", "A", 3, 480, depSec = 28_930), StopPass(ride, day, "L1", "T1", "B", 4, 486, 29_200, 29_230)),
        occupancy = listOf(OccupancyReport(ride, day, "L1", "T1", "A", 3, 2, 482)),
    )

    @Test fun nicknameAndGroupAreCleaned() {
        assertEquals("Lucas M", Online.cleanNickname("  Lucas   M "))
        assertNull(Online.cleanNickname("L"))
        assertEquals("11B-MAD", Online.cleanGroup(" 11b mad ").getOrThrow())
        assertNull(Online.cleanGroup("  ").getOrThrow())
        assertTrue(Online.cleanGroup("turma do 11.º B de Madeira Torres").isFailure)
        assertEquals("HOLIDAY", Online.dayType(LocalDate.of(2026, 12, 8)))
        assertEquals("SATURDAY", Online.dayType(LocalDate.of(2026, 12, 5)))
        assertEquals("WEEKDAY", Online.dayType(today))
    }

    @Test fun syncSendsOnlyWhatIsPendingAndMarksIt() {
        val http = Fake { _, _, _ -> HttpResult(201, "") }
        val b = Backend("https://x.test/", "pub", "2.6", http)
        val g = game()
        assertTrue(Sync.pending(g, today))
        val out = Sync.run(b, session, g, today, nowSec = 1000)
        assertNull(out.error)
        assertEquals(230, out.xpSent)
        assertEquals(listOf("xp_events", "time_reports", "stop_passes", "occupancy_reports"),
            http.calls.map { it.first.substringAfter("/rest/v1/").substringBefore("?") })
        assertTrue(http.calls.all { it.second["apikey"] == "pub" && it.second["Authorization"] == "Bearer tok" })
        val xp = Json.parseToJsonElement(http.calls[0].third!!).jsonArray
        assertEquals(listOf(100, 100, 30), xp.map { it.jsonObject["amount"]!!.jsonPrimitive.int })
        val reports = Json.parseToJsonElement(http.calls[1].third!!).jsonArray
        assertEquals(1, reports.size)
        assertEquals("2026-12-04", reports[0].jsonObject["service_day"]!!.jsonPrimitive.content)
        assertEquals(2, Json.parseToJsonElement(http.calls[2].third!!).jsonArray.size)

        val g2 = out.applyTo(g.copy(xp = 260))               // ganhou mais pontos durante o envio
        assertEquals(250, g2.xpSynced)
        assertTrue(g2.reports[0].uploaded); assertFalse(g2.reports[1].uploaded)
        assertTrue(g2.passes.all { it.uploaded } && g2.occupancy.all { it.uploaded })
        assertEquals(230, out.session.xpSentToday)
        // segunda vez: só os 10 pontos novos
        http.calls.clear()
        val out2 = Sync.run(b, out.session, g2, today, nowSec = 1100)
        assertEquals(10, out2.xpSent); assertEquals(1, http.calls.size)
    }

    @Test fun xpRespectsDailyLimitAndKeepsTheRestForTomorrow() {
        val http = Fake { _, _, _ -> HttpResult(201, "") }
        val b = Backend("https://x.test", "pub", "2.6", http)
        val g = GameState(xp = 1000)
        val out = Sync.run(b, session.copy(expiresAtSec = 500_000, xpDay = day, xpSentToday = 500), g, today, 1000)
        assertEquals(100, out.xpSent)
        val out2 = Sync.run(b, out.session, out.applyTo(g), today.plusDays(1), 90_000)
        assertEquals(600, out2.xpSent)
    }

    @Test fun networkFailureKeepsEverythingForLater() {
        val http = Fake { _, _, _ -> throw java.io.IOException("offline") }
        val out = Sync.run(Backend("https://x.test", "pub", "2.6", http), session, game(), today, 1000)
        assertEquals("Sem ligação", out.error); assertFalse(out.changed)
        assertEquals(game(), out.applyTo(game()))
    }

    @Test fun expiredTokenIsRefreshedFirst() {
        val http = Fake { _, url, _ ->
            if ("grant_type=refresh_token" in url) HttpResult(200, """{"access_token":"new","refresh_token":"r2","expires_in":3600,"user":{"id":"u1"}}""")
            else HttpResult(201, "")
        }
        val out = Sync.run(Backend("https://x.test", "pub", "2.6", http), session, game(), today, nowSec = 9_950)
        assertEquals("new", out.session.accessToken); assertEquals("r2", out.session.refreshToken)
        assertEquals("Bearer new", http.calls[1].second["Authorization"])
        assertTrue(out.session.joined)
    }

    @Test fun anonymousDisabledIsRecognised() {
        val http = Fake { _, _, _ -> HttpResult(422, """{"code":422,"error_code":"anonymous_provider_disabled","msg":"Anonymous sign-ins are disabled"}""") }
        val e = runCatching { Backend("https://x.test", "pub", "2.6", http).signInAnonymous(0) }.exceptionOrNull() as BackendException
        assertTrue(e.anonymousDisabled)
    }

    @Test fun inviteCodeIsCleanedSentAndRefusalIsRecognised() {
        assertEquals("TUT7K3M9", Online.cleanInvite(" tut-7k3m 9 "))
        assertNull(Online.cleanInvite("abc")); assertNull(Online.cleanInvite("  "))
        var ok = false
        val http = Fake { _, _, body ->
            if (ok) HttpResult(201, "")
            else HttpResult(400, """{"code":"TUT01","details":null,"hint":null,"message":"Código de convite inválido"}""")
        }
        val b = Backend("https://x.test", "pub", "2.7", http)
        val fresh = OnlineSession("u1", "tok", "ref", expiresAtSec = 10_000)
        val e = runCatching { b.saveProfile(fresh, "Lucas", null, "ERRADO99") }.exceptionOrNull() as BackendException
        assertTrue(e.inviteInvalid)
        ok = true
        assertTrue(b.saveProfile(fresh, "Lucas", "11B", "TUT7K3M9").joined)
        assertEquals("TUT7K3M9", Json.parseToJsonElement(http.calls[1].third!!).jsonObject["invite_code"]!!.jsonPrimitive.content)
        b.saveProfile(session, "Lucas M", "11B")                      // mudar a alcunha não leva código
        assertNull(Json.parseToJsonElement(http.calls[2].third!!).jsonObject["invite_code"])
    }

    @Test fun delayModelAdjustsExpectedTime() {
        val m = DelayModel(listOf(StopDelay("L1", "A", "WEEKDAY", 8, 5, 200, 420), StopDelay("L1", "B", "WEEKDAY", 8, 5, -240, 0)))
        assertEquals(3, m.usualDelayMin("L1", "A", today, 485))
        assertEquals(488, m.expected("L1", "A", today, 485))
        assertEquals(484, m.expected("L1", "B", today, 485))          // nunca adianta mais de 1 min
        assertNull(m.expected("L1", "A", today.plusDays(1), 485))     // sábado: sem medições
    }

    /** Teste real contra o projeto (só corre com TUT_IT_URL, TUT_IT_KEY, TUT_IT_EMAIL e TUT_IT_PASSWORD definidos; TUT_IT_INVITE = código de convite). */
    @Test fun integrationAgainstRealProject() {
        val url = System.getenv("TUT_IT_URL") ?: return
        val b = Backend(url, System.getenv("TUT_IT_KEY"), "it")
        val now = System.currentTimeMillis() / 1000
        val t = LocalDate.now(java.time.ZoneId.of("Europe/Lisbon")); val d = t.toEpochDay()
        var s = b.signInWithPassword(System.getenv("TUT_IT_EMAIL"), System.getenv("TUT_IT_PASSWORD"), now)
        assertTrue(s.signedIn)
        s = b.refresh(s, now)
        val invite = System.getenv("TUT_IT_INVITE")
        if (invite != null) {                                       // sem código, ou com um errado, o servidor recusa o perfil
            assertTrue((runCatching { b.saveProfile(s, "Teste IT", "IT-TEST") }.exceptionOrNull() as BackendException).inviteInvalid)
            assertTrue((runCatching { b.saveProfile(s, "Teste IT", "IT-TEST", "ERRADO999") }.exceptionOrNull() as BackendException).inviteInvalid)
        }
        s = b.saveProfile(s, "Teste IT", "IT-TEST", invite)
        s = b.saveProfile(s, "Teste IT2", "IT-TEST")              // atualizar também funciona
        val r = UUID.randomUUID().toString()
        val g = GameState(
            xp = 130,
            reports = listOf(TimeReport(d, ReportKind.BOARD, "IT", "IT-T1", "IT-A", 480, 482, true, 8, now, rideId = r),
                TimeReport(d, ReportKind.ALIGHT, "IT", "IT-T1", "IT-C", 495, 497, true, 9, now, rideId = r),
                TimeReport(d - 3, ReportKind.NO_SHOW, "IT", "IT-T0", "IT-A", 480, null, true, null, now)),
            passes = listOf(StopPass(r, d, "IT", "IT-T1", "IT-A", 3, 480, depSec = 28_930, accuracyM = 8),
                StopPass(r, d, "IT", "IT-T1", "IT-B", 4, 486, 29_200, 29_230, 9), StopPass(r, d, "IT", "IT-T1", "IT-C", 5, 495, arrSec = 29_800)),
            occupancy = listOf(OccupancyReport(r, d, "IT", "IT-T1", "IT-A", 3, 3, 482)),
        )
        val out = Sync.run(b, s, g, t, now)
        assertNull(out.error); assertEquals(130, out.xpSent); assertEquals(7, out.rowsSent)
        val g2 = out.applyTo(g)
        assertFalse(Sync.pending(g2, t))
        // repetir o envio das mesmas linhas não dá erro nem duplica
        val again = Sync.run(b, out.session, g.copy(xp = 130, xpSynced = 130), t, now + 1)
        assertNull(again.error); assertEquals(7, again.rowsSent)
        val board = b.leaderboard(out.session, "week", "IT-TEST")
        assertEquals(1, board.size); assertEquals("Teste IT2", board[0].nickname); assertEquals(130, board[0].xp); assertTrue(board[0].isMe)
        assertTrue(b.leaderboard(out.session, "all", null).any { it.isMe })
        b.groupLeaderboard(out.session, "week")
        assertNotNull(b.stopDelays(out.session))
        // um dia fora da janela é recusado pelo servidor e fica por enviar
        val old = Sync.run(b, out.session, GameState(passes = listOf(StopPass(UUID.randomUUID().toString(), d, "IT", "X", "IT-A", 1, 2000, depSec = 5))), t, now + 2)
        assertNotNull(old.error); assertEquals(0, old.rowsSent)
        if (System.getenv("TUT_IT_DELETE") != null) b.deleteMyData(out.session)
    }
}
