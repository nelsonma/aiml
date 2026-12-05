package pt.tut.core

/** Referência a um sítio mencionado numa pergunta. */
sealed interface PlaceRef {
    data class Place(val place: SavedPlace) : PlaceRef
    data class StopRef(val stop: Stop) : PlaceRef
}

enum class Intent { NEXT, ARRIVE_BY, DEPART_AT }

data class ParsedQuestion(
    val intent: Intent,
    val time: Int?,
    val origin: PlaceRef?,
    val destination: PlaceRef?,
)

/**
 * Interpretação simples (por regras) de perguntas em português, por exemplo:
 *  - "Tenho de estar na escola às 14h, a que horas tenho de estar na estação?"
 *  - "Para casa, quando passa o próximo?"
 *  - "Do terminal para o Hilarião às 9h30"
 */
class QuestionParser(private val data: TransitData, private val places: List<SavedPlace>) {

    private data class Candidate(val key: String, val ref: PlaceRef)

    private val candidates: List<Candidate> by lazy {
        val c = mutableListOf<Candidate>()
        for (p in places) {
            (listOf(p.name) + p.aliases).forEach { c += Candidate(TextNorm.normalize(it), PlaceRef.Place(p)) }
        }
        for (s in data.stops.values) {
            c += Candidate(TextNorm.normalize(s.name), PlaceRef.StopRef(s))
            // também o nome sem prefixos comuns ("Escola Secundária X" -> "X")
            val short = TextNorm.normalize(s.name)
                .replace(Regex("^(paragem|escola secundaria|escola basica|escola|bairro|rua|avenida|av|largo|praca) "), "")
            if (short.length >= 4) c += Candidate(short, PlaceRef.StopRef(s))
            // "Terminal Rodoviário (Expotorres)" -> "terminal rodoviario" e "expotorres"
            Regex("^(.*?)\\s*\\((.*)\\)\\s*$").find(s.name)?.let { m ->
                m.groupValues.drop(1).map { TextNorm.normalize(it) }.filter { it.length >= 4 }
                    .forEach { c += Candidate(it, PlaceRef.StopRef(s)) }
            }
        }
        // Primeira palavra do nome, quando só existe numa paragem ("terminal", "hilariao"...)
        val firstWords = data.stops.values.groupBy { TextNorm.normalize(it.name).substringBefore(' ') }
        for ((w, ss) in firstWords) {
            if (ss.size == 1 && w.length >= 5 && w !in GENERIC_WORDS) c += Candidate(w, PlaceRef.StopRef(ss.first()))
        }
        c.filter { it.key.isNotBlank() }.sortedByDescending { it.key.length }
    }

    fun parse(question: String): ParsedQuestion {
        var text = " " + TextNorm.normalize(question) + " "
        // Remove a parte que descreve a pergunta em si ("a que horas tenho de estar na estação/paragem")
        text = text.replace(
            Regex(" (a )?que horas (e que )?(tenho de|tenho que|devo|preciso de) (estar|ir|sair|apanhar)( o autocarro)?( (na|a|para a|ate a|pela) (estacao|paragem))?"),
            " ",
        )
        val time = parseTimeIn(text)
        val intent = when {
            Regex(" (estar|chegar|chego|ate as|antes das|antes da|entrar|entro) ").containsMatchIn(text) && time != null -> Intent.ARRIVE_BY
            Regex(" (sair|saio|partir|parto|depois das|a partir das|apanhar) ").containsMatchIn(text) && time != null -> Intent.DEPART_AT
            time != null -> Intent.ARRIVE_BY.takeIf { Regex(" (as|ate) ").containsMatchIn(text) && !Regex(" (sair|partir) ").containsMatchIn(text) } ?: Intent.DEPART_AT
            else -> Intent.NEXT
        }

        // Encontrar sítios mencionados (o nome mais longo ganha; sem sobreposições)
        val used = BooleanArray(text.length)
        val found = mutableListOf<Triple<Int, Candidate, String>>() // posição, candidato, preposição antes
        for (c in candidates) {
            var idx = text.indexOf(" ${c.key} ")
            while (idx >= 0) {
                val start = idx + 1; val end = start + c.key.length
                if ((start until end).none { used[it] }) {
                    (start until end).forEach { used[it] = true }
                    val before = text.substring(0, start).trim().split(" ").takeLast(2)
                    found += Triple(start, c, before.joinToString(" "))
                }
                idx = text.indexOf(" ${c.key} ", idx + 1)
            }
        }
        found.sortBy { it.first }
        val originWords = setOf("de", "do", "da", "desde", "partir do", "partir da", "sair de", "sair do", "sair da", "estou no", "estou na", "estou em")
        fun isOrigin(prep: String) = prep in originWords || prep.split(" ").last() in setOf("de", "do", "da", "desde")
        var origin: PlaceRef? = null
        var destination: PlaceRef? = null
        for ((_, c, prep) in found) {
            if (origin == null && isOrigin(prep) && found.size > 1) origin = c.ref
            else if (destination == null) destination = c.ref
        }
        return ParsedQuestion(intent, time, origin, destination)
    }

    companion object {
        private val GENERIC_WORDS = setOf("rotunda", "escola", "parque", "centro", "largo", "praca", "avenida", "estrada", "bairro", "quinta")

        fun parseTimeIn(normalizedText: String): Int? {
            val t = " $normalizedText "
            if (" meio dia " in t) return 12 * 60
            if (" meia noite " in t) return 0
            val m = Regex(" (?:as |a |ate as |antes das |pelas |para as |depois das )?(\\d{1,2})(?: ?(?:h|:|horas?) ?(\\d{2})?| ?h)(?:m|min)? ")
                .find(t)
                ?: Regex(" (?:as|pelas|antes das|depois das|ate as) (\\d{1,2}) ").find(t)
                ?: return null
            val h = m.groupValues[1].toInt()
            val min = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }?.toInt() ?: 0
            if (h > 23 || min > 59) return null
            return h * 60 + min
        }
    }
}

data class Answer(
    val summary: String,
    val journeys: List<Journey>,
    val question: ParsedQuestion?,
    /** Minutos para fazer o percurso todo a pé (quando é razoável). */
    val walkOnlyMin: Int? = null,
)

/** Junta o intérprete de perguntas, o planeador e os dados do utilizador. */
class Assistant(private val data: TransitData, private val planner: Planner = Planner(data)) {

    fun stopName(id: String) = data.stops[id]?.name ?: id

    fun answer(
        question: String,
        user: UserData,
        currentLat: Double?, currentLon: Double?,
        dayType: DayType, now: Int,
    ): Answer {
        val q = QuestionParser(data, user.places).parse(question)
        val dest = q.destination
            ?: return Answer("Não percebi para onde quer ir. Experimente: \"Tenho de estar na escola às 14h\" ou \"Quando passa o próximo para casa?\"", emptyList(), q)
        val origins = when (val o = q.origin) {
            null -> if (currentLat != null && currentLon != null) planner.accessFromPoint(currentLat, currentLon)
                    else return Answer("Preciso da sua localização (ou diga de onde parte: \"de casa para a escola\").", emptyList(), q)
            else -> accessFor(o)
        }
        return plan(q.intent, q.time, origins, accessFor(dest), destName(dest), dayType, now, q)
    }

    fun runRoutine(r: Routine, user: UserData, currentLat: Double?, currentLon: Double?, dayType: DayType, now: Int): Answer {
        val destRef: PlaceRef = r.destinationPlaceId?.let { id -> user.places.find { it.id == id }?.let { PlaceRef.Place(it) } }
            ?: r.destinationStopId?.let { data.stops[it] }?.let { PlaceRef.StopRef(it) }
            ?: return Answer("O destino deste habitual já não existe.", emptyList(), null)
        val origins = r.originStopId?.let { listOf(StopAccess(it, 0)) }
            ?: if (currentLat != null && currentLon != null) planner.accessFromPoint(currentLat, currentLon)
            else return Answer("Preciso da sua localização para este habitual.", emptyList(), null)
        val intent = when (r.mode) { RoutineMode.NEXT -> Intent.NEXT; RoutineMode.ARRIVE_BY -> Intent.ARRIVE_BY; RoutineMode.DEPART_AT -> Intent.DEPART_AT }
        return plan(intent, r.time, origins, accessFor(destRef), destName(destRef), dayType, now, null)
    }

    fun plan(
        intent: Intent, time: Int?, origins: List<StopAccess>, dests: List<StopAccess>, destName: String,
        dayType: DayType, now: Int, q: ParsedQuestion?,
    ): Answer {
        if (origins.any { o -> o.walkMin <= 2 && dests.any { it.stopId == o.stopId && it.walkMin <= 2 } }) {
            return Answer("Já está junto de $destName.", emptyList(), q)
        }
        val base = planBus(intent, time, origins, dests, destName, dayType, now, q)
        // Alternativa a pé: compensa quando é curta ou mais rápida do que o autocarro
        val walk = origins.flatMap { o -> dests.mapNotNull { d -> planner.walkBetween(o.stopId, d.stopId)?.let { o.walkMin + it + d.walkMin } } }
            .minOrNull()?.takeIf { it <= 45 } ?: return base
        val best = base.journeys.firstOrNull()
        val busDoorToDoor = best?.let { it.arriveAt - maxOf(it.leaveAt, now) }
        return when {
            best == null -> base.copy(summary = "A pé demora cerca de $walk min até $destName. " + base.summary, walkOnlyMin = walk)
            walk <= 12 || busDoorToDoor != null && walk <= busDoorToDoor ->
                base.copy(summary = base.summary + " A pé demora cerca de $walk min, pode compensar.", walkOnlyMin = walk)
            else -> base.copy(walkOnlyMin = walk)
        }
    }

    private fun planBus(
        intent: Intent, time: Int?, origins: List<StopAccess>, dests: List<StopAccess>, destName: String,
        dayType: DayType, now: Int, q: ParsedQuestion?,
    ): Answer {
        return when (intent) {
            Intent.ARRIVE_BY -> {
                val deadline = time ?: now
                // Só opções a que ainda se chega a tempo (sair a partir de agora)
                val all = planner.arriveBy(origins, dests, dayType, deadline, count = 20)
                val js = all.filter { it.lastLeave >= now }.take(3)
                if (js.isEmpty() && all.isNotEmpty() && deadline > now)
                    Answer("Já não dá para chegar a $destName às ${formatTime(deadline)} de autocarro. O último que servia saía às ${formatTime(all.first().leaveAt)}.", emptyList(), q)
                else if (js.isEmpty() && deadline <= now)
                    Answer("Às ${formatTime(deadline)} já passou a hora. Veja o próximo autocarro ou pergunte por outra hora.", emptyList(), q)
                else if (js.isEmpty()) Answer("Não encontrei autocarros que cheguem a $destName até às ${formatTime(deadline)}.", js, q)
                else {
                    val j = js.first()
                    val alt = js.drop(1).joinToString(" ou ") { "${formatTime(it.departure)} (${stopName(it.boardingStopId)})" }
                    Answer(
                        "Para estar em $destName às ${formatTime(deadline)}, esteja na paragem ${stopName(j.boardingStopId)} às " +
                            "${formatTime(j.departure)} (${if (j.leaveAt <= now) "sair já" else "sair às " + formatTime(j.leaveAt)}, " +
                            "chega às ${formatTime(j.arriveAt)})." +
                            if (alt.isNotEmpty()) " Alternativas mais cedo: $alt." else "",
                        js, q,
                    )
                }
            }
            Intent.DEPART_AT, Intent.NEXT -> {
                val from = if (intent == Intent.NEXT) now else time ?: now
                val js = planner.departAfter(origins, dests, dayType, from)
                if (js.isEmpty()) Answer("Não há mais autocarros hoje para $destName depois das ${formatTime(from)}.", js, q)
                else {
                    val j = js.first()
                    val wait = j.departure - now
                    val waitTxt = if (intent == Intent.NEXT && wait >= 0) " (daqui a $wait min)" else ""
                    Answer(
                        "O próximo para $destName passa em ${stopName(j.boardingStopId)} às ${formatTime(j.departure)}$waitTxt" +
                            " e chega às ${formatTime(j.arriveAt)}." +
                            js.drop(1).takeIf { it.isNotEmpty() }?.let { r -> " Seguintes: " + r.joinToString(", ") { formatTime(it.departure) } + "." }.orEmpty(),
                        js, q,
                    )
                }
            }
        }
    }

    fun accessFor(ref: PlaceRef): List<StopAccess> = when (ref) {
        is PlaceRef.Place -> planner.accessForPlace(ref.place)
        is PlaceRef.StopRef -> listOf(StopAccess(ref.stop.id, 0))
    }

    fun destName(ref: PlaceRef) = when (ref) {
        is PlaceRef.Place -> ref.place.name
        is PlaceRef.StopRef -> ref.stop.name
    }
}
