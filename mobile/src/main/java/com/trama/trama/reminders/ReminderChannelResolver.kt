package com.trama.trama.reminders

import com.trama.trama.data.epg.EpgChannelMatcher
import com.trama.trama.data.model.mylist.SportsListEntry
import com.trama.trama.data.model.mylist.TvListEntry
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.ui.player.PlayerZapChannelLoader
import com.trama.trama.ui.player.model.PlayerChannelItem
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ReminderChannelResolver(
    private val myListRepository: MyListRepository,
    private val playerZapChannelLoader: PlayerZapChannelLoader,
    private val playlistRepository: PlaylistRepository
) {

    suspend fun resolveChannel(itemKey: String): PlayerChannelItem? = withContext(Dispatchers.IO) {
        when (val payload = myListRepository.getReminderPayload(itemKey)) {
            is ReminderPayload.Tv -> resolveTvChannel(payload.entry)
            is ReminderPayload.Sports -> resolveSportsChannelByName(payload.entry.channelsName)
            null -> null
        }
    }

    suspend fun resolveSportsChannelByName(channelsName: String): PlayerChannelItem? =
        withContext(Dispatchers.IO) {
            findChannelInAllChannels(channelsName)
        }

    /** Canal de una entrada de programa o recordatorio de "Mi lista" (también la usa Mi lista para "Ver"). */
    suspend fun resolveEntryChannel(entry: TvListEntry): PlayerChannelItem? = withContext(Dispatchers.IO) { resolveTvChannel(entry) }

    private suspend fun resolveTvChannel(entry: TvListEntry): PlayerChannelItem? {
        if (entry.channelId.startsWith("SPORTS:") || entry.channelId.startsWith("SPORTS_TOPIC:")) {
            findChannelInAllChannels(entry.channelName)?.let { channel ->
                return channel.withProgramTitle(entry.programName)
            }
        }

        findInAllChannels(
            channelId = entry.channelId,
            channelName = entry.channelName,
            programTitle = entry.programName
        )?.let { return it }

        val storedUrl = entry.channelStreamUrl?.trim().orEmpty()
        if (storedUrl.isBlank()) return null

        val userAgent = entry.playlistId?.let { playlistRepository.getPlaylistById(it)?.userAgent }
        return PlayerChannelItem(
            channelId = entry.channelId,
            title = entry.channelName,
            programTitle = entry.programName,
            streamUrl = storedUrl,
            userAgent = userAgent,
            logoUrl = entry.channelLogoUrl
        )
    }

    private suspend fun findChannelInAllChannels(channelsName: String): PlayerChannelItem? {
        val channelNames = channelsName.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (channelNames.isEmpty()) return null

        val allChannels = playerZapChannelLoader.loadAllChannels()
        if (allChannels.isEmpty()) return null

        channelNames.forEach { name ->
            matchChannelByName(allChannels, name)?.let { return it }
        }
        return null
    }

    private suspend fun findInAllChannels(
        channelId: String,
        channelName: String,
        programTitle: String = ""
    ): PlayerChannelItem? {
        val allChannels = playerZapChannelLoader.loadAllChannels()
        if (allChannels.isEmpty()) return null

        if (channelId.isNotBlank()) {
            allChannels.firstOrNull { it.channelId == channelId }?.let { channel ->
                return channel.withProgramTitle(programTitle)
            }
        }

        matchChannelByName(allChannels, channelName)?.let { channel ->
            return channel.withProgramTitle(programTitle)
        }
        return null
    }

    /**
     * Índice de títulos ya normalizados de una lista de canales. Antes cada búsqueda normalizaba
     * el título de TODOS los canales (miles) dos veces, y Deportes la lanza por cada tarjeta que
     * entra en pantalla (para saber si muestra el icono de ver) y otra vez al pulsar OK: al
     * desplazarse por una rejilla de eventos eso competía con el dibujado y se notaba a tirones.
     * Se reconstruye solo si cambia la lista (la de [PlayerZapChannelLoader] es la misma instancia
     * mientras no cambie el catálogo) y memoriza además el resultado por nombre buscado.
     */
    private class ChannelNameIndex(
        val source: List<PlayerChannelItem>,
        normalize: (String) -> String
    ) {
        val normalizedTitles: List<String> = source.map { normalize(it.title) }
        val exact: Map<String, PlayerChannelItem> = HashMap<String, PlayerChannelItem>().apply {
            source.forEachIndexed { i, channel -> putIfAbsent(normalizedTitles[i], channel) }
        }
        val resolved = ConcurrentHashMap<String, Optional<PlayerChannelItem>>()
    }

    @Volatile
    private var channelNameIndex: ChannelNameIndex? = null

    private fun indexFor(channels: List<PlayerChannelItem>): ChannelNameIndex {
        channelNameIndex?.takeIf { it.source === channels }?.let { return it }
        return ChannelNameIndex(channels, ::normalizeChannelTitle).also { channelNameIndex = it }
    }

    private fun matchChannelByName(
        channels: List<PlayerChannelItem>,
        rawName: String
    ): PlayerChannelItem? {
        val normalized = normalizeChannelTitle(rawName)
        if (normalized.isBlank()) return null

        val index = indexFor(channels)
        return index.resolved.getOrPut(normalized) {
            // Mismo criterio y orden que antes: coincidencia exacta y, si no, por inclusión.
            val match = index.exact[normalized]
                ?: index.normalizedTitles.indexOfFirst { channelTitle ->
                    channelTitle.contains(normalized) || normalized.contains(channelTitle)
                }.takeIf { it >= 0 }?.let { channels[it] }
            Optional.ofNullable(match)
        }.orElse(null)
    }

    private fun PlayerChannelItem.withProgramTitle(programTitle: String): PlayerChannelItem {
        if (programTitle.isBlank() || this.programTitle == programTitle) return this
        return copy(programTitle = programTitle)
    }

    private fun normalizeChannelTitle(value: String): String =
        EpgChannelMatcher.normalize(value)
}

sealed class ReminderPayload {
    data class Tv(val entry: TvListEntry) : ReminderPayload()
    data class Sports(val entry: SportsListEntry) : ReminderPayload()
}
