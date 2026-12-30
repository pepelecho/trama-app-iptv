package com.trama.trama.data.sports

import com.trama.trama.R
import com.trama.trama.data.model.sports.SportsEventRecord
import com.trama.trama.data.model.sports.SportsFeaturedRule
import com.trama.trama.ui.content.model.SportsCardItem
import com.trama.trama.ui.content.model.SportsEvent
import java.util.Date

object SportsEventMapper {
    fun isEventLive(record: SportsEventRecord, current: Date = Date()): Boolean {
        val start = SportsEventSorter.parseDate(record.fechaInicio)
        val end = SportsEventSorter.parseDate(record.fechaFin)
        return !current.before(start) && current.before(end)
    }

    fun toSportsEvent(
        record: SportsEventRecord,
        isFavorite: Boolean,
        current: Date = Date()
    ): SportsEvent {
        val startDate = SportsEventSorter.parseDate(record.fechaInicio)
        val logos = SportsChannelHelper.channelLogos(record.canal)
        return SportsEvent(
            name = record.eventoLocal.ifBlank { record.evento },
            date = SportsDateHelper.formatearFecha(startDate),
            sportType = SportsNames.sport(record.deporte),
            league = SportsNames.league(record.liga),
            hours = SportsDateHelper.formatearHora(startDate),
            isLive = isEventLive(record, current),
            isFavorite = isFavorite,
            channelsname = SportsChannelHelper.channelNames(record.canal),
            imageUrl = SportsDeporteHelper.drawableNameForSport(record.deporte),
            logoUrl1 = logos.getOrNull(0),
            logoUrl2 = logos.getOrNull(1),
            logoUrl3 = logos.getOrNull(2),
            logoUrl4 = logos.getOrNull(3),
            startTimeMs = startDate.time,
            eventId = record.id,
            idTopic = record.idTopic,
            canSetReminder = startDate.time > current.time
        )
    }

    fun buildSportCards(
        events: List<SportsEventRecord>,
        priorities: Map<String, Int>
    ): List<SportsCardItem> {
        return SportsEventVisibility.filterForUi(events)
            .map { it.deporte }
            .distinct()
            .sortedBy { priorities[it] ?: Int.MAX_VALUE }
            .map { sport ->
                SportsCardItem(
                    text = SportsNames.sport(sport),
                    value = sport,
                    type = "deporte",
                    iconResId = R.drawable.baseball
                )
            }
    }

    fun buildTournamentCards(
        events: List<SportsEventRecord>,
        priorities: Map<String, Int>
    ): List<SportsCardItem> {
        val filtered = SportsEventVisibility.filterForUi(events)
        val leagueSportMap = filtered.associate { it.liga to it.deporte }
        return filtered.map { it.liga }
            .distinct()
            .sortedBy { league ->
                val sport = leagueSportMap[league]
                priorities[sport] ?: Int.MAX_VALUE
            }
            .map { league ->
                SportsCardItem(
                    text = SportsNames.league(league),
                    value = league,
                    type = "torneo",
                    iconResId = R.drawable.trophy
                )
            }
    }

    fun mapEvents(
        records: List<SportsEventRecord>,
        featuredRules: List<SportsFeaturedRule>,
        current: Date = Date()
    ): List<SportsEvent> {
        // las reglas se preparan una vez para toda la lista
        val featured = SportsFeaturedMatcher.featuredEvents(records, featuredRules).toHashSet()
        return records.map { record ->
            toSportsEvent(record = record, isFavorite = record in featured, current = current)
        }
    }
}
