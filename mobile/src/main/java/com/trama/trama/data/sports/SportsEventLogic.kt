package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsEventRecord
import com.trama.trama.data.model.sports.SportsFeaturedRule
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object SportsEventVisibility {
    fun filterForUi(events: List<SportsEventRecord>, now: Date = Date()): List<SportsEventRecord> =
        events.filter { isVisibleInUi(it, now) }

    /**
     * La API devuelve A PROPÓSITO eventos de ayer (otras apps les asignan resultados; es su forma
     * de operar, no un fallo): aquí no se necesitan y NO deben mostrarse. La regla va por la
     * fecha de INICIO, no por la de fin: antes bastaba con que el evento terminase hoy a las
     * 00:00 o de madrugada (p. ej. un partido 21:30→00:00 o 23:50→02:20) para que siguiera
     * saliendo todo el día siguiente con fecha de ayer. Única excepción: un evento que empezó
     * ayer y TODAVÍA se está jugando (madrugada) se mantiene hasta que acabe.
     */
    fun isVisibleInUi(record: SportsEventRecord, now: Date = Date()): Boolean {
        val start = SportsEventSorter.parseDate(record.fechaInicio)
        if (!start.before(startOfDay(now))) return true
        val end = SportsEventSorter.parseDate(record.fechaFin)
        return end.after(now)
    }

    private fun startOfDay(date: Date): Date =
        Calendar.getInstance(SportsDateHelper.displayZone()).apply {
            time = date
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.time
}

object SportsEventSorter {
    private var sportPriority: Map<String, Int> = emptyMap()

    fun updatePriorities(priorities: Map<String, Int>) {
        sportPriority = priorities
    }

    /**
     * Orden: deporte (el que elija el usuario), día y liga; dentro de la liga, prioridad del evento y
     * hora. Cada liga va entera y ocupa el puesto de su evento de más prioridad (a igualdad, el
     * que empiece antes).
     */
    fun sortBySportPriority(
        events: List<SportsEventRecord>,
        priorities: Map<String, Int> = sportPriority
    ): List<SportsEventRecord> {
        val best = compareBy<SportsEventRecord>(
            { eventPriority(it.fechaInicio) },
            { parseDate(it.fechaInicio) }
        )
        val leagueLead = events.groupBy(::leagueKey).mapValues { (_, league) -> league.minWith(best) }
        return events.sortedWith(
            compareBy<SportsEventRecord>(
                { priorities[it.deporte] ?: Int.MAX_VALUE },
                { it.deporte },
                { it.fechaInicio.take(10) }
            )
                .thenBy(best) { leagueLead.getValue(leagueKey(it)) }
                .thenBy { it.liga }
                .then(best)
        )
    }

    private fun leagueKey(event: SportsEventRecord) =
        Triple(event.deporte, event.fechaInicio.take(10), event.liga)

    /**
     * Play Arena publica la prioridad del evento en los segundos de la hora de inicio (no se ven
     * en pantalla): 0 primer nivel en televisión, 1 primer nivel, 2 en televisión, 3 el resto.
     */
    private fun eventPriority(dateString: String): Int =
        dateString.substringBefore('.').substringAfterLast(':').toIntOrNull() ?: 0

    // SimpleDateFormat no es thread-safe: se cachea uno por hilo en vez de crear una
    // instancia nueva en cada comparación de orden (parseDate se llama en el comparador
    // de sortBySportPriority, potencialmente miles de veces por refresco de Deportes).
    private val dateFormatPerThread = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    }

    // interpretar la fecha es caro y las mismas se piden miles de veces al construir la pantalla.
    // La zona va en la clave: la misma hora escrita es otro instante si el aparato cambia de zona.
    private val parsedDates = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun parseDate(dateString: String): Date {
        val zone = java.util.TimeZone.getDefault()
        val key = zone.id + "|" + dateString
        parsedDates[key]?.let { return Date(it) }
        val format = dateFormatPerThread.get()!!
        format.timeZone = zone
        val parsed = format.parse(dateString.substringBefore('.')) ?: return Date()
        if (parsedDates.size >= MAX_PARSED_DATES) parsedDates.clear()
        parsedDates[key] = parsed.time
        return parsed
    }

    private const val MAX_PARSED_DATES = 5000
}

object SportsEventClassifier {
    data class ClassifiedEvents(
        val nowEvents: List<SportsEventRecord>,
        val upcomingEvents: List<SportsEventRecord>,
        val tomorrowEvents: List<SportsEventRecord>,
        val moreEvents: List<SportsEventRecord>
    )

    fun classify(
        events: List<SportsEventRecord>,
        priorities: Map<String, Int>
    ): ClassifiedEvents {
        val nowEvents = mutableListOf<SportsEventRecord>()
        val upcomingEvents = mutableListOf<SportsEventRecord>()
        val tomorrowEvents = mutableListOf<SportsEventRecord>()
        val moreEvents = mutableListOf<SportsEventRecord>()
        val currentDate = Date()

        events.forEach { event ->
            val start = SportsEventSorter.parseDate(event.fechaInicio)
            val end = SportsEventSorter.parseDate(event.fechaFin)

            if (isNow(start, end, currentDate)) {
                nowEvents.add(event)
            }

            when {
                isToday(start, currentDate) -> upcomingEvents.add(event)
                isTomorrow(start, currentDate) -> tomorrowEvents.add(event)
                else -> {
                    val notTodayOrTomorrow = !isToday(start, currentDate) && !isTomorrow(start, currentDate)
                    if (notTodayOrTomorrow && end.after(currentDate)) {
                        moreEvents.add(event)
                    }
                }
            }
        }

        return ClassifiedEvents(
            nowEvents = SportsEventSorter.sortBySportPriority(nowEvents, priorities),
            upcomingEvents = SportsEventSorter.sortBySportPriority(upcomingEvents, priorities),
            tomorrowEvents = SportsEventSorter.sortBySportPriority(tomorrowEvents, priorities),
            moreEvents = SportsEventSorter.sortBySportPriority(moreEvents, priorities)
        )
    }

    private fun isNow(start: Date, end: Date, current: Date): Boolean {
        return !current.before(start) && current.before(end)
    }

    private fun isToday(start: Date, current: Date): Boolean {
        val cal = Calendar.getInstance(SportsDateHelper.displayZone())
        cal.time = current
        val today = cal.get(Calendar.DAY_OF_YEAR)
        cal.time = start
        return today == cal.get(Calendar.DAY_OF_YEAR)
    }

    private fun isTomorrow(start: Date, current: Date): Boolean {
        val cal = Calendar.getInstance(SportsDateHelper.displayZone())
        cal.time = current
        cal.add(Calendar.DAY_OF_YEAR, 1)
        val tomorrow = cal.get(Calendar.DAY_OF_YEAR)
        cal.time = start
        return tomorrow == cal.get(Calendar.DAY_OF_YEAR)
    }
}

object SportsFeaturedMatcher {
    fun featuredEvents(
        events: List<SportsEventRecord>,
        rules: List<SportsFeaturedRule>
    ): List<SportsEventRecord> {
        if (rules.isEmpty()) return emptyList()

        val normalizedEvents = events.map { event ->
            Triple(
                event,
                SportsTextUtils.normalizar(event.deporte) to SportsTextUtils.normalizar(event.liga),
                SportsTextUtils.normalizar(event.evento + " " + event.eventoLocal)
            )
        }

        val featured = LinkedHashSet<SportsEventRecord>()
        rules.sortedBy { it.sortOrder }.forEach { rule ->
            val sportVariants = SportsTextUtils.generarVariacionesSinonimos(rule.deporte)
            val tournamentVariants = SportsTextUtils.generarVariacionesSinonimos(rule.torneo)
            val eventVariants = SportsTextUtils.generarVariacionesSinonimos(rule.evento)

            normalizedEvents.forEach { (event, sportAndLeague, eventName) ->
                val (sport, league) = sportAndLeague
                if (rule.deporte.isNotBlank() && sportVariants.none { sport == it }) return@forEach
                if (tournamentVariants.isNotEmpty() && tournamentVariants.none { league.contains(it) }) return@forEach
                if (eventVariants.isNotEmpty() && eventVariants.none { eventName.contains(it) }) return@forEach
                if (SportsEventExclusionMatcher.shouldExcludeForRule(event.liga, event.evento, rule, event.genero)) {
                    return@forEach
                }
                featured.add(event)
            }
        }
        return featured.toList()
    }

    fun isFeatured(event: SportsEventRecord, rules: List<SportsFeaturedRule>): Boolean =
        featuredEvents(listOf(event), rules).isNotEmpty()
}
