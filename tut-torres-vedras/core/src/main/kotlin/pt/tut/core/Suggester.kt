package pt.tut.core

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow

/**
 * Registo de uma consulta feita na app (pergunta, habitual, formulário ou sugestão aceite).
 * Guardado só no telemóvel.
 */
@Serializable
data class HistoryEntry(
    val epochDay: Long,
    val dayOfWeek: Int,             // 1 = segunda … 7 = domingo
    val minuteOfDay: Int,           // quando a consulta foi feita
    val originStopId: String? = null, // paragem de partida (escolhida ou a mais próxima)
    val lat: Double? = null,        // onde o utilizador estava (se conhecido)
    val lon: Double? = null,
    val destPlaceId: String? = null,
    val destStopId: String? = null,
    val mode: RoutineMode = RoutineMode.NEXT,
    val targetTime: Int? = null,    // hora pedida (ARRIVE_BY / DEPART_AT)
) {
    val destKey get() = destPlaceId?.let { "P:$it" } ?: "S:$destStopId"
}

/** Uma sugestão de percurso pronta a mostrar. */
data class Suggestion(
    val destRef: PlaceRef,
    val destName: String,
    val originStopId: String?,
    val mode: RoutineMode,
    val targetTime: Int?,
    val score: Double,
    val occurrences: Int,
    val reason: String,
    val answer: Answer,
) {
    val journey get() = answer.journeys.firstOrNull()
    /** Confiança suficiente para avisar com notificação. */
    val confident get() = occurrences >= 3 && score >= 1.5
}

/**
 * "Inteligência" da app: com base no histórico (dia da semana, hora, local) e nos habituais,
 * adivinha para onde o utilizador quer ir agora e calcula logo o percurso.
 */
class Suggester(private val data: TransitData, private val planner: Planner = Planner(data)) {
    private val assistant = Assistant(data, planner)

    data class Context(val now: LocalDateTime, val lat: Double?, val lon: Double?)

    fun suggest(user: UserData, history: List<HistoryEntry>, ctx: Context, max: Int = 2): List<Suggestion> {
        val nowMin = ctx.now.hour * 60 + ctx.now.minute
        val today = ctx.now.toLocalDate().toEpochDay()
        val dow = ctx.now.dayOfWeek.value
        val dayType = ServiceCalendar.dayType(ctx.now.toLocalDate())

        data class Acc(var score: Double = 0.0, var n: Int = 0, val entries: MutableList<Pair<HistoryEntry, Double>> = mutableListOf())
        val groups = linkedMapOf<String, Acc>()

        for (e in history) {
            val ageDays = (today - e.epochDay).coerceAtLeast(0)
            val recency = 0.5.pow(ageDays / 30.0)                      // meia-vida de 30 dias
            val dt = circularDiff(nowMin, e.minuteOfDay)
            if (dt > 150) continue
            val timeW = exp(-(dt * dt) / (2.0 * 45 * 45))               // ~45 min de tolerância
            val dayW = when {
                e.dayOfWeek == dow -> 1.0
                isWeekend(e.dayOfWeek) == isWeekend(dow) -> 0.6
                else -> 0.1
            }
            val locW = if (ctx.lat != null && ctx.lon != null && e.lat != null && e.lon != null)
                exp(-Geo.distanceMeters(ctx.lat, ctx.lon, e.lat, e.lon) / 600.0).coerceAtLeast(0.05)
            else 0.5
            val w = recency * timeW * dayW * locW
            if (w < 0.02) continue
            val acc = groups.getOrPut(e.destKey) { Acc() }
            acc.score += w; acc.n++; acc.entries += e to w
        }

        // Habituais contam como um "prior": se a hora alvo está próxima, sobem na lista.
        for (r in user.routines) {
            val key = r.destinationPlaceId?.let { "P:$it" } ?: "S:${r.destinationStopId}"
            val relevant = when (r.mode) {
                RoutineMode.NEXT -> 0.3
                else -> r.time?.let { t -> val d = t - nowMin; if (d in 0..120) 1.0 - d / 240.0 else 0.0 } ?: 0.0
            }
            if (relevant > 0) {
                val acc = groups.getOrPut(key) { Acc() }
                acc.score += relevant
                acc.entries += HistoryEntry(today, dow, nowMin, r.originStopId, null, null,
                    r.destinationPlaceId, r.destinationStopId, r.mode, r.time) to relevant * 2
            }
        }

        return groups.entries.sortedByDescending { it.value.score }.mapNotNull { (key, acc) ->
            val destRef = resolve(key, user) ?: return@mapNotNull null
            val dests = assistant.accessFor(destRef)
            // Se já está no destino, não sugerir
            if (ctx.lat != null && ctx.lon != null && dests.any { d ->
                    data.stops[d.stopId]?.let { Geo.distanceMeters(ctx.lat, ctx.lon, it.lat, it.lon) < 250 } == true
                }) return@mapNotNull null

            // Modo e hora alvo: o mais pesado no grupo; hora = mediana ponderada
            val mode = acc.entries.groupBy { it.first.mode }.maxBy { g -> g.value.sumOf { it.second } }.key
            val target = acc.entries.filter { it.first.mode == mode }.mapNotNull { (e, w) -> e.targetTime?.let { it to w } }
                .let(::weightedMedian)
            // Origem: localização atual, senão a paragem de partida mais habitual
            val learnedOrigin = acc.entries.mapNotNull { (e, w) -> e.originStopId?.let { it to w } }
                .groupBy({ it.first }, { it.second }).maxByOrNull { it.value.sum() }?.key
            val origins = if (ctx.lat != null && ctx.lon != null) planner.accessFromPoint(ctx.lat, ctx.lon)
                else learnedOrigin?.let { listOf(StopAccess(it, 0)) } ?: return@mapNotNull null
            val name = assistant.destName(destRef)

            val intent = when {
                mode == RoutineMode.ARRIVE_BY && target != null && target > nowMin -> Intent.ARRIVE_BY
                mode == RoutineMode.DEPART_AT && target != null && target >= nowMin -> Intent.DEPART_AT
                else -> Intent.NEXT
            }
            var answer = assistant.plan(intent, target, origins, dests, name, dayType, nowMin, null)
            // "chegar até" mas já não dá a tempo? então o próximo
            if (intent == Intent.ARRIVE_BY && answer.journeys.isEmpty()) {
                answer = assistant.plan(Intent.NEXT, null, origins, dests, name, dayType, nowMin, null)
            }
            if (answer.journeys.isEmpty()) return@mapNotNull null

            Suggestion(destRef, name, if (ctx.lat == null) learnedOrigin else null, mode, target, acc.score, acc.n,
                reason(name, acc.n, dow, acc.entries.map { it.first.minuteOfDay }, mode, target), answer)
        }.take(max)
    }

    private fun resolve(key: String, user: UserData): PlaceRef? = when {
        key.startsWith("P:") -> user.places.find { it.id == key.drop(2) }?.let { PlaceRef.Place(it) }
        key.startsWith("S:") -> data.stops[key.drop(2)]?.let { PlaceRef.StopRef(it) }
        else -> null
    }

    private fun reason(name: String, n: Int, dow: Int, minutes: List<Int>, mode: RoutineMode, target: Int?): String {
        if (n == 0) return "Habitual: $name"
        val day = DAY_NAMES[dow - 1]
        val typical = minutes.sorted()[minutes.size / 2]
        return when {
            mode == RoutineMode.ARRIVE_BY && target != null -> "Costuma ir para $name ($day), para chegar às ${formatTime(target)}"
            else -> "Costuma ir para $name por volta das ${formatTime(roundTo(typical, 15))} ($day)"
        }
    }

    companion object {
        private val DAY_NAMES = listOf("segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo")
        fun isWeekend(dow: Int) = dow == DayOfWeek.SATURDAY.value || dow == DayOfWeek.SUNDAY.value
        fun circularDiff(a: Int, b: Int): Int { val d = abs(a - b) % 1440; return min(d, 1440 - d) }
        private fun roundTo(m: Int, step: Int) = ((m + step / 2) / step) * step
        fun weightedMedian(xs: List<Pair<Int, Double>>): Int? {
            if (xs.isEmpty()) return null
            val sorted = xs.sortedBy { it.first }
            val half = sorted.sumOf { it.second } / 2
            var acc = 0.0
            for ((v, w) in sorted) { acc += w; if (acc >= half) return v }
            return sorted.last().first
        }

        /** Cria um registo de histórico. */
        fun entry(
            now: LocalDateTime, originStopId: String?, lat: Double?, lon: Double?,
            dest: PlaceRef, mode: RoutineMode, targetTime: Int?,
        ) = HistoryEntry(
            epochDay = now.toLocalDate().toEpochDay(), dayOfWeek = now.dayOfWeek.value,
            minuteOfDay = now.hour * 60 + now.minute, originStopId = originStopId, lat = lat, lon = lon,
            destPlaceId = (dest as? PlaceRef.Place)?.place?.id, destStopId = (dest as? PlaceRef.StopRef)?.stop?.id,
            mode = mode, targetTime = targetTime,
        )
    }
}
