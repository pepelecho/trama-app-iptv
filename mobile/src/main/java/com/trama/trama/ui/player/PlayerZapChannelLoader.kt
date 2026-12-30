package com.trama.trama.ui.player

import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.core.util.CatchupSupport
import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.ChannelOptionsKey
import com.trama.trama.core.util.LiveStreamUrlResolver
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.repository.AllChannelEntriesCache
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class PlayerZapChannelLoader(
    private val allChannelEntriesCache: AllChannelEntriesCache,
    private val playlistRepository: PlaylistRepository,
    private val channelOptionsStore: ChannelOptionsStore,
    private val currentCatalogRevision: () -> Long
) {

    private val cacheMutex = Mutex()
    private var cachedRevision: Long? = null
    private var cachedChannels: List<PlayerChannelItem> = emptyList()

    /**
     * Con canales de varias playlists, recorrer TODO el catálogo (loadAllChannelEntries) para
     * construir la lista de zapeo puede tardar varios segundos — suficiente para que "siguiente"
     * y "anterior" parecieran no responder justo al abrir el reproductor. El recorrido en sí se
     * cachea de forma compartida con otros consumidores del catálogo completo, ver
     * [AllChannelEntriesCache]: si el Home ya lo pidió (p. ej. al construir su fila "En directo")
     * mientras el usuario navegaba antes de abrir el reproductor, aquí se reutiliza al instante en
     * vez de repetir el escaneo. El resultado YA transformado a [PlayerChannelItem] (resolver
     * playlist/URLs/catchup por canal) se cachea aquí aparte, por revisión ([currentCatalogRevision]):
     * solo el primer canal reproducido tras un cambio real de catálogo paga esa transformación.
     */
    suspend fun loadAllChannels(): List<PlayerChannelItem> = cacheMutex.withLock {
        val revision = currentCatalogRevision()
        if (revision == cachedRevision && cachedChannels.isNotEmpty()) {
            return@withLock cachedChannels
        }
        val loaded = loadChannels(allChannelEntriesCache.get())
        cachedRevision = revision
        cachedChannels = loaded
        loaded
    }

    suspend fun loadChannels(entries: List<TvGuideChannelEntry>): List<PlayerChannelItem> =
        withContext(Dispatchers.IO) {
            if (entries.isEmpty()) return@withContext emptyList()
            val playlistCache = mutableMapOf<Long, PlaylistEntity?>()
            entries.mapNotNull { entry ->
                val playlist = playlistCache.getOrPut(entry.playlistId) {
                    playlistRepository.getPlaylistById(entry.playlistId)
                }
                toPlayerChannelItem(entry, playlist)
            }
        }

    private fun toPlayerChannelItem(
        entry: TvGuideChannelEntry,
        playlist: PlaylistEntity?
    ): PlayerChannelItem? {
        val streamUrls = LiveStreamUrlResolver.resolveAlternatives(playlist, entry.item)
        val url = streamUrls.firstOrNull()?.trim().orEmpty()
        if (url.isBlank()) return null
        val channelId = ChannelKeyResolver.compositeKey(entry.playlistId, entry.item)
        val optionsKey = ChannelOptionsKey.build(entry.playlistId, entry.item, url)
        return PlayerChannelItem(
            channelId = channelId,
            title = entry.item.name,
            streamUrl = url,
            streamUrlAlternatives = streamUrls.drop(1),
            userAgent = playlist?.userAgent,
            logoUrl = entry.item.logo.orEmpty(),
            hasCatchup = CatchupSupport.channelHasCatchup(playlist, entry.item),
            playlistId = entry.playlistId,
            streamId = entry.item.streamId,
            catchupArchiveDays = CatchupArchiveWindow.channelArchiveDays(entry.item),
            catchupArchiveStartMs = CatchupArchiveWindow.archiveStartMs(
                playlist,
                CatchupArchiveWindow.channelArchiveDays(entry.item)
            ) ?: 0L,
            optionsKey = optionsKey
        )
    }
}
