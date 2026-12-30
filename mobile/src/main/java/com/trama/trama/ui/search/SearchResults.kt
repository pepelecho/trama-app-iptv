package com.trama.trama.ui.search

import android.annotation.SuppressLint
import com.trama.trama.core.util.CatchupSupport
import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.LiveStreamUrlResolver
import com.trama.trama.data.epg.EpgRoomEngine
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.ui.content.model.ProgramActionContext
import com.trama.trama.ui.content.model.ProgramItem
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.home.model.HomePosterItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SearchResults(
    val query: String,
    val movies: List<HomePosterItem>,
    val series: List<HomePosterItem>,
    val programs: List<ProgramItem>,
    val sports: List<SportsEvent>,
    val isSearching: Boolean = false
) {
    val hasQuery: Boolean get() = query.length >= com.trama.trama.data.search.SearchTextMatcher.MIN_QUERY_LENGTH

    val isEmpty: Boolean get() =
        hasQuery &&
            movies.isEmpty() &&
            series.isEmpty() &&
            programs.isEmpty() &&
            sports.isEmpty()

    companion object {
        fun empty(query: String = "") = SearchResults(
            query = query,
            movies = emptyList(),
            series = emptyList(),
            programs = emptyList(),
            sports = emptyList()
        )
    }
}

object SearchDisplayMapper {

    @SuppressLint("ConstantLocale")
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    private val dayMonthFormat = DateTimeFormatter.ofPattern("d 'de' MMM", Locale.forLanguageTag("es-ES"))
    private val zoneId: ZoneId = ZoneId.systemDefault()

    fun toProgramItem(
        hit: EpgRoomEngine.ProgramSearchHit,
        channelLogoUrl: String,
        channelName: String,
        entry: TvGuideChannelEntry?,
        playlist: PlaylistEntity?,
        optionsKey: String = ""
    ): ProgramItem {
        val start = Instant.ofEpochMilli(hit.program.startTime).atZone(zoneId)
        val end = Instant.ofEpochMilli(hit.program.endTime).atZone(zoneId)
        val timeRange = "${timeFormat.format(start)}h - ${timeFormat.format(end)}h · $channelName"
        val description = buildString {
            hit.program.category?.takeIf { it.isNotBlank() }?.let { append(it) }
            hit.program.description?.takeIf { it.isNotBlank() }?.let { desc ->
                if (isNotEmpty()) append("\n\n")
                append(desc)
            }
        }
        return ProgramItem(
            fecha = formatDateLabel(hit.program.startTime),
            titulo = hit.program.name,
            hora = timeRange,
            descripcion = description,
            urlLogo = channelLogoUrl,
            // Identidad por canal DEL USUARIO cuando lo hay: dos canales de la lista pueden compartir
            // el mismo canal EPG (mismo tvg-id) y son dos resultados distintos.
            sourceKey = "search:${entry?.let { ChannelKeyResolver.compositeKey(it.playlistId, it.item) } ?: hit.channelId}:" +
                "${hit.program.startTime}:${hit.program.name}",
            actionContext = buildActionContext(entry, playlist, channelLogoUrl, channelName, hit.program, optionsKey)
        )
    }

    private fun buildActionContext(
        entry: TvGuideChannelEntry?,
        playlist: PlaylistEntity?,
        channelLogoUrl: String,
        channelName: String,
        program: TvProgram,
        optionsKey: String
    ): ProgramActionContext? {
        if (entry == null) return null
        val streamUrls = LiveStreamUrlResolver.resolveAlternatives(playlist, entry.item)
        val channel = TvChannel(
            id = ChannelKeyResolver.compositeKey(entry.playlistId, entry.item),
            name = channelName,
            logoUrl = channelLogoUrl,
            programs = listOf(program),
            streamUrl = streamUrls.firstOrNull(),
            streamUrlAlternatives = streamUrls.drop(1),
            playlistId = entry.playlistId,
            userAgent = playlist?.userAgent,
            epgLoaded = true,
            hasCatchup = CatchupSupport.channelHasCatchup(playlist, entry.item),
            streamId = entry.item.streamId,
            optionsKey = optionsKey
        )
        return ProgramActionContext(channel = channel, program = program)
    }

    private fun formatDateLabel(timestamp: Long): String {
        val target = Instant.ofEpochMilli(timestamp).atZone(zoneId).toLocalDate()
        val today = Instant.now().atZone(zoneId).toLocalDate()
        val tomorrow = today.plusDays(1)

        return when (target) {
            today -> "Hoy"
            tomorrow -> "Mañana"
            else -> dayMonthFormat.format(target)
        }
    }
}
