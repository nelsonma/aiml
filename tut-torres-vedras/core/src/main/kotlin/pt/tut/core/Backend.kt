package pt.tut.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate

/*
 * Ligação à base de dados partilhada (Supabase): conta anónima, classificação, envio das medições de viagem.
 * Só usa o URL do projeto e a chave pública; o que cada conta pode fazer é decidido no servidor (RLS).
 */

/** Sessão online deste telemóvel (conta anónima: sem email nem password). */
@Serializable
data class OnlineSession(
    val userId: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtSec: Long = 0,
    val nickname: String = "",
    val groupCode: String? = null,
    /** Já tem perfil no servidor (aceitou participar). */
    val joined: Boolean = false,
    /** XP enviado hoje (o servidor limita por dia). */
    val xpDay: Long = 0,
    val xpSentToday: Int = 0,
) {
    val signedIn get() = accessToken.isNotEmpty() && userId.isNotEmpty()
}

data class LeaderRow(val rank: Int, val nickname: String, val groupCode: String?, val xp: Int, val isMe: Boolean)
data class GroupRow(val rank: Int, val groupCode: String, val students: Int, val xp: Int, val xpPerStudent: Int)

/** Atraso habitual medido numa paragem (por linha, tipo de dia e hora). */
@Serializable
data class StopDelay(val lineId: String, val stopId: String, val dayType: String, val hour: Int, val buses: Int,
                     val medianSec: Int, val p85Sec: Int)

/** Resposta do tempo real: [enabled] falso = desligado no servidor (não vale a pena insistir). */
class LiveReply(val enabled: Boolean, val atSec: Long, val observations: List<LiveObs>)

class BackendException(val status: Int, val errorCode: String?, message: String) : Exception(message) {
    /** O projeto ainda não aceita contas anónimas. */
    val anonymousDisabled get() = errorCode == "anonymous_provider_disabled"
    val dailyLimit get() = message?.contains("Limite diário") == true
    /** O código de convite não existe ou foi desativado. */
    val inviteInvalid get() = errorCode == "TUT01"
    val unauthorized get() = status == 401
}

data class HttpResult(val code: Int, val body: String)

fun interface HttpTransport {
    fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResult
}

object UrlTransport : HttpTransport {
    override fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResult {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 15_000; c.readTimeout = 25_000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) } }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            return HttpResult(code, text)
        } finally { c.disconnect() }
    }
}

object Online {
    const val XP_DAILY_LIMIT = 600
    /** Os registos podem ser enviados até 7 dias depois (telemóveis sem dados móveis). */
    const val UPLOAD_DAYS = 7L

    /** Alcunha válida (2 a 20 caracteres) ou nulo. */
    fun cleanNickname(s: String): String? = s.trim().replace(Regex("\\s+"), " ").takeIf { it.length in 2..20 }

    /** Código de turma: maiúsculas, letras/números/hífen, 2 a 12 (ex.: "11B-MAD"). Vazio = sem turma. */
    fun cleanGroup(s: String): Result<String?> {
        val g = s.trim().uppercase().replace(Regex("[\\s_/.]+"), "-")
        return when {
            g.isEmpty() -> Result.success(null)
            Regex("^[A-Z0-9-]{2,12}$").matches(g) -> Result.success(g)
            else -> Result.failure(IllegalArgumentException("O código da turma só pode ter letras, números e hífen (2 a 12)."))
        }
    }

    /** Código de convite: só letras e números, em maiúsculas (4 a 16). Nulo se não tiver esse formato. */
    fun cleanInvite(s: String): String? = s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.takeIf { it.length in 4..16 }

    /** Tipo de dia para as estatísticas. */
    fun dayType(d: LocalDate): String = when {
        ServiceCalendar.isHoliday(d) -> "HOLIDAY"
        d.dayOfWeek == DayOfWeek.SUNDAY -> "SUNDAY"
        d.dayOfWeek == DayOfWeek.SATURDAY -> "SATURDAY"
        else -> "WEEKDAY"
    }
}

class Backend(
    baseUrl: String,
    private val apiKey: String,
    private val appVersion: String,
    private val http: HttpTransport = UrlTransport,
) {
    private val base = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    private fun call(method: String, path: String, token: String?, body: JsonElement?, prefer: String? = null): String {
        val h = buildMap {
            put("apikey", apiKey)
            put("Content-Type", "application/json")
            put("Accept", "application/json")
            if (token != null) put("Authorization", "Bearer $token")
            if (prefer != null) put("Prefer", prefer)
        }
        val r = http.send(method, base + path, h, body?.toString())
        if (r.code in 200..299) return r.body
        val o = runCatching { json.parseToJsonElement(r.body).jsonObject }.getOrNull()
        fun s(k: String) = (o?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
        throw BackendException(r.code, s("error_code") ?: s("code"), s("msg") ?: s("message") ?: s("error_description") ?: "HTTP ${r.code}")
    }

    private fun session(body: String, nowSec: Long, old: OnlineSession?): OnlineSession {
        val o = json.parseToJsonElement(body).jsonObject
        val token = o["access_token"]?.jsonPrimitive?.content ?: throw BackendException(200, null, "Resposta sem sessão")
        val id = o["user"]?.jsonObject?.get("id")?.jsonPrimitive?.content ?: old?.userId ?: ""
        return (old ?: OnlineSession()).copy(
            userId = id, accessToken = token,
            refreshToken = o["refresh_token"]?.jsonPrimitive?.content ?: "",
            expiresAtSec = nowSec + (o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600),
        )
    }

    /** Cria uma conta anónima para este telemóvel. */
    fun signInAnonymous(nowSec: Long): OnlineSession =
        session(call("POST", "/auth/v1/signup", null, buildJsonObject { }), nowSec, null)

    /** Entrar com email e password (painel de administração e testes; a app não usa). */
    fun signInWithPassword(email: String, password: String, nowSec: Long): OnlineSession =
        session(call("POST", "/auth/v1/token?grant_type=password", null,
            buildJsonObject { put("email", email); put("password", password) }), nowSec, null)

    fun refresh(s: OnlineSession, nowSec: Long): OnlineSession =
        session(call("POST", "/auth/v1/token?grant_type=refresh_token", null,
            buildJsonObject { put("refresh_token", s.refreshToken) }), nowSec, s)

    /** Sessão com token válido (renova se estiver a acabar). */
    fun fresh(s: OnlineSession, nowSec: Long): OnlineSession = if (s.expiresAtSec - nowSec < 120) refresh(s, nowSec) else s

    /** Cria/atualiza o perfil (alcunha e turma). Para criar é preciso o código de convite [invite]; para mudar não. */
    fun saveProfile(s: OnlineSession, nickname: String, group: String?, invite: String? = null): OnlineSession {
        call("POST", "/rest/v1/profiles?on_conflict=id", s.accessToken,
            buildJsonObject {
                put("id", s.userId); put("nickname", nickname); put("group_code", group?.let(::JsonPrimitive) ?: JsonNull)
                if (invite != null) put("invite_code", invite)
            },
            prefer = "resolution=merge-duplicates,return=minimal")
        return s.copy(nickname = nickname, groupCode = group, joined = true)
    }

    /** Insere linhas; as que já lá estão (mesma chave [onConflict]) são ignoradas. */
    fun insert(s: OnlineSession, table: String, onConflict: String, rows: List<JsonObject>) {
        for (chunk in rows.chunked(200))
            call("POST", "/rest/v1/$table?on_conflict=$onConflict", s.accessToken, JsonArray(chunk),
                prefer = "resolution=ignore-duplicates,return=minimal")
    }

    private fun rpc(s: OnlineSession, fn: String, args: JsonObject): JsonArray =
        call("POST", "/rest/v1/rpc/$fn", s.accessToken, args).let { if (it.isBlank()) JsonArray(emptyList()) else json.parseToJsonElement(it) as? JsonArray ?: JsonArray(emptyList()) }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.content.toDoubleOrNull()?.toInt() } ?: 0

    /** Classificação: [period] "week" ou "all"; [group] código da turma ou nulo para todos. */
    fun leaderboard(s: OnlineSession, period: String, group: String?, limit: Int = 50): List<LeaderRow> =
        rpc(s, "leaderboard", buildJsonObject { put("p_period", period); put("p_group", group?.let(::JsonPrimitive) ?: JsonNull); put("p_limit", limit) })
            .map { it.jsonObject }.map {
                LeaderRow(it.int("rank"), it.str("nickname") ?: "?", it.str("group_code"), it.int("xp"),
                    (it["is_me"] as? JsonPrimitive)?.booleanOrNull == true)
            }

    /** Turma contra turma (média por aluno). */
    fun groupLeaderboard(s: OnlineSession, period: String): List<GroupRow> =
        rpc(s, "group_leaderboard", buildJsonObject { put("p_period", period) }).map { it.jsonObject }.map {
            GroupRow(it.int("rank"), it.str("group_code") ?: "?", it.int("students"), it.int("xp"), it.int("xp_per_student"))
        }

    /** Atrasos habituais por paragem (só onde já há pelo menos 3 autocarros medidos). */
    fun stopDelays(s: OnlineSession, days: Int = 60): List<StopDelay> =
        rpc(s, "stop_delay_stats", buildJsonObject { put("p_days", days) }).map { it.jsonObject }.map {
            StopDelay(it.str("line_id") ?: "", it.str("stop_id") ?: "", it.str("day_type") ?: "", it.int("hour"), it.int("buses"),
                it.int("median_delay_sec"), it.int("p85_delay_sec"))
        }

    /**
     * Tempo real (experimental): previsões em direto do motor oficial da Barraqueiro, pedidas pela base de dados.
     * Com [line] (número, ex.: "799") e [stopId], pede essa paragem; devolve sempre o que foi visto há pouco por toda a gente.
     */
    fun live(s: OnlineSession, line: String?, stopId: String?): LiveReply {
        val body = call("POST", "/rest/v1/rpc/rt_live", s.accessToken, buildJsonObject {
            if (line != null && stopId != null) { put("p_line", line); put("p_stop", stopId) }
        })
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return LiveReply(false, 0, emptyList())
        val at = (o["at"] as? JsonPrimitive)?.longOrNull ?: 0
        fun JsonObject.dbl(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()
        fun JsonObject.optInt(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.intOrNull ?: it.content.toDoubleOrNull()?.toInt() }
        fun obs(e: JsonObject, l: String?, st: String?, atSec: Long): LiveObs? {
            val eta = e.optInt("eta") ?: return null
            return LiveObs(l ?: return null, st ?: return null, eta, e.optInt("back") ?: return null, e.optInt("next"),
                e.str("vehicle"), e.dbl("lat"), e.dbl("lon"), atSec, e.optInt("sched"))
        }
        val out = ArrayList<LiveObs>()
        (o["recent"] as? JsonArray)?.forEach { e ->
            (e as? JsonObject)?.let { obs(it, it.str("line"), it.str("stop"), (it["at"] as? JsonPrimitive)?.longOrNull ?: at) }?.let(out::add)
        }
        (o["live"] as? JsonArray)?.forEach { e -> (e as? JsonObject)?.let { obs(it, line, stopId, at) }?.let(out::add) }
        return LiveReply((o["enabled"] as? JsonPrimitive)?.booleanOrNull == true, at, out)
    }

    /** Apaga o perfil, os pontos e os trajetos partilhados; as medições de viagem ficam sem ligação à conta. */
    fun deleteMyData(s: OnlineSession) { call("POST", "/rest/v1/rpc/delete_my_data", s.accessToken, buildJsonObject { }) }

    // ------------------------------------------------------------------ linhas a enviar

    private fun day(epochDay: Long) = LocalDate.ofEpochDay(epochDay)
    private fun uuidOrNull(s: String) = if (s.length == 36) JsonPrimitive(s) else JsonNull

    fun row(r: TimeReport) = buildJsonObject {
        put("service_day", day(r.epochDay).toString()); put("day_type", Online.dayType(day(r.epochDay)))
        put("kind", r.kind.name); put("line_id", r.lineId); put("trip_id", r.tripId); put("stop_id", r.stopId)
        put("scheduled", r.scheduled); put("actual", r.actual?.let(::JsonPrimitive) ?: JsonNull)
        put("gps_ok", r.gps); put("accuracy_m", r.accuracyM?.coerceIn(0, 5000)?.let(::JsonPrimitive) ?: JsonNull)
        put("app_version", appVersion); put("ride_id", uuidOrNull(r.rideId))
    }

    fun row(p: StopPass) = buildJsonObject {
        put("ride_id", p.rideId); put("service_day", day(p.epochDay).toString()); put("day_type", Online.dayType(day(p.epochDay)))
        put("line_id", p.lineId); put("trip_id", p.tripId); put("stop_id", p.stopId); put("seq", p.seq)
        put("scheduled", p.scheduled)
        put("arr_sec", p.arrSec?.let(::JsonPrimitive) ?: JsonNull); put("dep_sec", p.depSec?.let(::JsonPrimitive) ?: JsonNull)
        put("accuracy_m", p.accuracyM?.coerceIn(0, 5000)?.let(::JsonPrimitive) ?: JsonNull); put("app_version", appVersion)
    }

    fun row(o: OccupancyReport) = buildJsonObject {
        put("ride_id", o.rideId); put("service_day", day(o.epochDay).toString()); put("day_type", Online.dayType(day(o.epochDay)))
        put("line_id", o.lineId); put("trip_id", o.tripId); put("stop_id", o.stopId); put("seq", o.seq)
        put("level", o.level); put("at_min", o.atMin)
    }
}

/** Envio do que está por enviar (pontos, registos de horário, passagens, lotação). */
object Sync {
    class Outcome(
        val session: OnlineSession,
        private val reportKeys: Set<String>, private val passKeys: Set<String>, private val occKeys: Set<String>,
        val xpSent: Int,
        /** Mensagem do problema, se alguma coisa não seguiu (tenta-se outra vez mais tarde). */
        val error: String?,
    ) {
        val rowsSent get() = reportKeys.size + passKeys.size + occKeys.size
        val changed get() = rowsSent > 0 || xpSent > 0

        /** Marca como enviado no estado atual (que pode ter mudado entretanto). */
        fun applyTo(g: GameState): GameState = if (!changed) g else g.copy(
            xpSynced = g.xpSynced + xpSent,
            reports = g.reports.map { if (key(it) in reportKeys) it.copy(uploaded = true) else it },
            passes = g.passes.map { if (key(it) in passKeys) it.copy(uploaded = true) else it },
            occupancy = g.occupancy.map { if (key(it) in occKeys) it.copy(uploaded = true) else it },
        )
    }

    private fun key(r: TimeReport) = "${r.epochDay}|${r.kind}|${r.tripId}|${r.rideId}"
    private fun key(p: StopPass) = "${p.rideId}|${p.seq}"
    private fun key(o: OccupancyReport) = "${o.rideId}|${o.stopId}"

    /** Há alguma coisa para enviar? */
    fun pending(g: GameState, today: LocalDate): Boolean {
        val from = today.toEpochDay() - Online.UPLOAD_DAYS
        return g.xp > g.xpSynced || g.reports.any { !it.uploaded && it.epochDay >= from } ||
            g.passes.any { !it.uploaded && it.epochDay >= from } || g.occupancy.any { !it.uploaded && it.epochDay >= from }
    }

    fun run(b: Backend, s0: OnlineSession, g: GameState, today: LocalDate, nowSec: Long): Outcome {
        if (!s0.signedIn || !s0.joined) return Outcome(s0, emptySet(), emptySet(), emptySet(), 0, null)
        var s = s0
        val rk = HashSet<String>(); val pk = HashSet<String>(); val ok = HashSet<String>()
        var xpSent = 0
        var error: String? = null
        val from = today.toEpochDay() - Online.UPLOAD_DAYS

        /** Envia um grupo; devolve false se for para parar (sem rede / sessão inválida). */
        fun step(send: () -> Unit, done: () -> Unit): Boolean = try {
            send(); done(); true
        } catch (e: BackendException) {
            when {
                e.dailyLimit -> { done(); true }                       // o servidor não aceita mais hoje: não insistir
                e.unauthorized || e.status >= 500 -> { error = e.message; false }
                else -> { error = e.message; true }                    // fica para tentar outra vez (expira ao fim de 7 dias)
            }
        } catch (e: Exception) { error = "Sem ligação"; false }

        try { s = b.fresh(s, nowSec) } catch (e: Exception) {
            return Outcome(s0, rk, pk, ok, 0, (e as? BackendException)?.message ?: "Sem ligação")
        }

        // 1) pontos
        val delta = (g.xp - g.xpSynced).coerceAtLeast(0)
        val sentToday = if (s.xpDay == today.toEpochDay()) s.xpSentToday else 0
        val send = minOf(delta, Online.XP_DAILY_LIMIT - sentToday).coerceAtLeast(0)
        var go = true
        if (send > 0) {
            val rows = ArrayList<JsonObject>(); var left = send; var i = 0
            while (left > 0) { val a = minOf(100, left); rows += buildJsonObject { put("amount", a); put("reason", "sync"); put("ref", "s$nowSec-${i++}") }; left -= a }
            try {
                b.insert(s, "xp_events", "user_id,reason,ref", rows)
                xpSent = send
                s = s.copy(xpDay = today.toEpochDay(), xpSentToday = sentToday + send)
            } catch (e: BackendException) {
                error = e.message
                if (e.dailyLimit) s = s.copy(xpDay = today.toEpochDay(), xpSentToday = Online.XP_DAILY_LIMIT)
                go = !(e.unauthorized || e.status >= 500)
            } catch (e: Exception) { error = "Sem ligação"; go = false }
        }

        // 2) registos de horário, 3) passagens nas paragens, 4) lotação
        val reports = g.reports.filter { !it.uploaded && it.epochDay >= from }
        if (go && reports.isNotEmpty())
            go = step({ b.insert(s, "time_reports", "user_id,service_day,kind,trip_id", reports.map(b::row)) }) { rk += reports.map(::key) }
        val passes = g.passes.filter { !it.uploaded && it.epochDay >= from && it.rideId.length == 36 && (it.arrSec != null || it.depSec != null) }
        if (go && passes.isNotEmpty())
            go = step({ b.insert(s, "stop_passes", "ride_id,seq", passes.map(b::row)) }) { pk += passes.map(::key) }
        val occ = g.occupancy.filter { !it.uploaded && it.epochDay >= from && it.rideId.length == 36 }
        if (go && occ.isNotEmpty())
            step({ b.insert(s, "occupancy_reports", "ride_id,stop_id", occ.map(b::row)) }) { ok += occ.map(::key) }

        return Outcome(s, rk, pk, ok, xpSent, error)
    }
}

/** Atrasos habituais aprendidos com as viagens de toda a gente: melhora a hora prevista de passagem. */
class DelayModel(delays: List<StopDelay>) {
    private val byKey = delays.associateBy { key(it.lineId, it.stopId, it.dayType, it.hour) }
    val size get() = byKey.size
    private fun key(line: String, stop: String, dayType: String, hour: Int) = "$line|$stop|$dayType|$hour"

    /** Atraso habitual (minutos, arredondado; negativo = costuma passar antes) ou nulo se não houver medições. */
    fun usualDelayMin(lineId: String, stopId: String, date: LocalDate, scheduledMin: Int): Int? {
        val d = byKey[key(lineId, stopId, Online.dayType(date), scheduledMin / 60)] ?: return null
        return Math.round(d.medianSec / 60.0).toInt()
    }

    /** Hora prevista de passagem (minutos): horário + atraso habitual. Nunca adianta mais de 1 minuto, por segurança. */
    fun expected(lineId: String, stopId: String, date: LocalDate, scheduledMin: Int): Int? =
        usualDelayMin(lineId, stopId, date, scheduledMin)?.let { scheduledMin + it.coerceAtLeast(-1) }

    companion object { val EMPTY = DelayModel(emptyList()) }
}
