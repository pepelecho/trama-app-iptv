package com.trama.trama.ui.player

import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.core.util.CatchupSupport
import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.LiveStreamUrlResolver
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgRoomEngine
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.data.repository.AllChannelEntriesCache
import com.trama.trama.data.repository.EpgResolutionCache
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.ui.player.model.PlayerChannelItem
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PlayerChannelEpgEnricher(
    private val epgResolutionCache: EpgResolutionCache,
    private val allChannelEntriesCache: AllChannelEntriesCache,
    private val playlistRepository: PlaylistRepository,
    private val currentCatalogRevision: () -> Long
) {

    // Sin esto, reabrir la guía (o volver a un canal ya visto) repetía SIEMPRE el recorrido
    // completo de resolución (findEntry) para cada canal, aunque nada hubiera cambiado desde la
    // última vez — el motivo de que la guía "no recordara nada" entre aperturas. La resolución de
    // EPG en sí (resolveChannelEpg) usa [EpgResolutionCache], compartida con TvViewModel (Guía TV
    // de móvil), que sí se recreaba en cada visita a esa pestaña sin caché propia. Este caché de
    // entradas es un singleton de AppContainer (vive mientras vive la app, no solo la sesión del
    // reproductor), así que sobrevive a cerrar y reabrir el reproductor. Se invalida por
    // revisión, no por tiempo: sigue siendo válido mientras el catálogo no cambie de verdad
    // ([currentCatalogRevision]) — la franja "en emisión ahora" no depende de esto: se recalcula
    // siempre al vuelo a partir de la hora actual sobre la lista de programas cacheada.
    private data class CachedEntry(val entry: TvGuideChannelEntry, val catalogRevision: Long)

    private val entryCache = ConcurrentHashMap<String, CachedEntry>()

    suspend fun enrich(
        channel: PlayerChannelItem,
        wallClockMs: Long? = null,
        fullHistory: Boolean = false
    ): PlayerChannelItem = withContext(Dispatchers.IO) {
        val entry = findEntry(channel) ?: return@withContext channel
        enrich(channel, entry, wallClockMs, fullHistory)
    }

    suspend fun enrich(
        channel: PlayerChannelItem,
        entry: TvGuideChannelEntry,
        wallClockMs: Long? = null,
        fullHistory: Boolean = false
    ): PlayerChannelItem = withContext(Dispatchers.IO) {
        val playlist = playlistRepository.getPlaylistById(entry.playlistId)
        applyEpg(
            channel = channel,
            entry = entry,
            playlist = playlist,
            epg = cachedChannelEpg(entry, fullHistory),
            wallClockMs = wallClockMs
        )
    }

    /**
     * Lote para la guía del reproductor: un [EpgResolutionCache.resolveBatch] por playlist
     * en vez de [enrich] canal a canal. Ventana de lista (no historial de catch-up).
     */
    suspend fun enrichRange(
        channels: List<PlayerChannelItem>,
        wallClockMsByIndex: Map<Int, Long?> = emptyMap()
    ): List<PlayerChannelItem> = withContext(Dispatchers.IO) {
        if (channels.isEmpty()) return@withContext channels
        val entries = findEntries(channels)
        val epgByIndex = HashMap<Int, EpgRoomEngine.ChannelEpg?>(channels.size)
        val pending = entries.mapIndexedNotNull { index, entry ->
            entry?.let { index to it }
        }
        pending.groupBy { it.second.playlistId }.forEach { (playlistId, group) ->
            // Igual que en TvViewModel/HomeLiveRepository: un lote que falla no debe dejar esos
            // canales "sin intentar" -- sin esto, cada paso de D-pad en la guía del reproductor
            // volvía a pedir lo mismo, que volvía a fallar, compitiendo por E/S con el resto.
            val results = runCatching {
                epgResolutionCache.resolveBatch(playlistId = playlistId, items = group.map { it.second.item })
            }.getOrElse { error ->
                TramaLog.w(TAG, "Fallo resolviendo EPG en lote para playlist=$playlistId (${group.size} canales)", error)
                List(group.size) { null }
            }
            group.forEachIndexed { resultIndex, (channelIndex, _) ->
                epgByIndex[channelIndex] = results.getOrNull(resultIndex)
            }
        }
        val playlistCache = mutableMapOf<Long, PlaylistEntity?>()
        channels.mapIndexed { index, channel ->
            val entry = entries[index] ?: return@mapIndexed channel
            val playlist = playlistCache.getOrPut(entry.playlistId) {
                playlistRepository.getPlaylistById(entry.playlistId)
            }
            applyEpg(
                channel = channel,
                entry = entry,
                playlist = playlist,
                epg = epgByIndex[index],
                wallClockMs = wallClockMsByIndex[index]
            )
        }
    }

    private fun applyEpg(
        channel: PlayerChannelItem,
        entry: TvGuideChannelEntry,
        playlist: PlaylistEntity?,
        epg: EpgRoomEngine.ChannelEpg?,
        wallClockMs: Long?
    ): PlayerChannelItem {
        val programs = epg?.programs.orEmpty()
        val scheduled = if (wallClockMs != null) {
            PlayerChannelProgramSchedule.applyAtWallClock(channel, programs, wallClockMs)
        } else {
            PlayerChannelProgramSchedule.apply(channel, programs)
        }
        return scheduled.copy(
            hasCatchup = CatchupSupport.channelHasCatchup(playlist, entry.item),
            playlistId = entry.playlistId,
            streamId = entry.item.streamId ?: channel.streamId,
            catchupArchiveDays = CatchupArchiveWindow.channelArchiveDays(entry.item),
            catchupArchiveStartMs = CatchupArchiveWindow.archiveStartMs(
                playlist,
                CatchupArchiveWindow.channelArchiveDays(entry.item)
            ) ?: channel.catchupArchiveStartMs,
            epgPrograms = programs
        )
    }

    private suspend fun cachedChannelEpg(
        entry: TvGuideChannelEntry,
        fullHistory: Boolean
    ): EpgRoomEngine.ChannelEpg? =
        epgResolutionCache.resolve(
            playlistId = entry.playlistId,
            item = entry.item,
            fullHistory = fullHistory
        )

    private suspend fun findEntry(channel: PlayerChannelItem): TvGuideChannelEntry? =
        findEntries(listOf(channel)).firstOrNull()

    /**
     * Versión en lote de la resolución de entradas -- antes cada canal (incluso dentro de
     * [enrichRange]) pagaba su propia consulta Room para reidentificarse, uno detrás de otro:
     * con listas grandes, eso dominaba por completo el tiempo total de un rango de guía aunque
     * la resolución de fuente EPG en sí ([EpgResolutionCache.resolveBatch]) fuera casi
     * instantánea. Agrupa por playlist y hace UNA consulta `IN` por streamId en vez de una por
     * canal (ver [PlaylistRepository.findChannelsByStreamIds]); solo cae al recorrido completo
     * de la playlist para los canales que de verdad lo necesitan (sin streamId, o coincidencia
     * por url/nombre).
     */
    private suspend fun findEntries(channels: List<PlayerChannelItem>): List<TvGuideChannelEntry?> {
        if (channels.isEmpty()) return emptyList()
        val revision = currentCatalogRevision()
        val results = arrayOfNulls<TvGuideChannelEntry>(channels.size)
        val pendingByPlaylist = LinkedHashMap<Long, MutableList<Int>>()
        val pendingWithoutPlaylist = mutableListOf<Int>()

        channels.forEachIndexed { index, channel ->
            val cached = entryCache[channelCacheKey(channel)]
            if (cached != null && cached.catalogRevision == revision) {
                results[index] = cached.entry
                return@forEachIndexed
            }
            // El canal ya trae su propia playlistId (PlayerChannelItem.fromHomeSlider/
            // fromTvChannel): buscarlo solo ahí evita escanear el catálogo COMPLETO de todas las
            // playlists activas solo para encontrar un canal que ya sabíamos de qué lista era.
            val playlistId = channel.playlistId
            if (playlistId != null) {
                pendingByPlaylist.getOrPut(playlistId) { mutableListOf() }.add(index)
            } else {
                pendingWithoutPlaylist.add(index)
            }
        }

        for ((playlistId, indices) in pendingByPlaylist) {
            val playlist = playlistRepository.getPlaylistById(playlistId) ?: continue

            val targetKeyByIndex = LinkedHashMap<Int, String>()
            for (index in indices) {
                val key = channels[index].channelId.takeIf { it.isNotBlank() }
                    ?.let { ChannelKeyResolver.parseCompositeChannelId(it) }
                    ?.second
                if (key != null) targetKeyByIndex[index] = key
            }

            // Atajo indexado por lote: la mayoría de los canales llegan aquí con channelId ya
            // conocido y su itemKey ES el streamId (ChannelKeyResolver.itemKey solo cae a
            // url/nombre cuando no hay streamId) -- una única consulta IN por índice
            // ("playlistId","streamId") resuelve todo el lote de esa playlist sin recorrerla.
            // Se verifica igualmente itemKey(item) == targetKey antes de aceptar cada resultado,
            // así que si un targetKey en realidad era una url o un nombre esto simplemente no lo
            // encuentra y cae al recorrido de siempre más abajo -- no cambia qué se considera un
            // match, solo cuántas consultas Room hacen falta para encontrarlo.
            if (targetKeyByIndex.isNotEmpty()) {
                val byStreamId = playlistRepository.findChannelsByStreamIds(
                    playlistId,
                    targetKeyByIndex.values.distinct()
                )
                for ((index, key) in targetKeyByIndex) {
                    val item = byStreamId[key] ?: continue
                    if (ChannelKeyResolver.itemKey(item) != key) continue
                    results[index] = TvGuideChannelEntry(
                        item = item,
                        playlistId = playlistId,
                        playlistName = playlist.name,
                        categoryKey = TvGuideConstants.ALL_CHANNELS_ID
                    )
                }
            }

            for (index in indices) {
                if (results[index] != null) continue
                results[index] = findEntryInPlaylistScan(playlistId, playlist, channels[index])
            }
        }

        for (index in pendingWithoutPlaylist) {
            results[index] = findEntryWithoutKnownPlaylist(channels[index])
        }

        channels.forEachIndexed { index, channel ->
            results[index]?.let { entryCache[channelCacheKey(channel)] = CachedEntry(it, revision) }
        }
        return results.toList()
    }

    private fun channelCacheKey(channel: PlayerChannelItem): String =
        channel.channelId.takeIf { it.isNotBlank() } ?: "url:${channel.streamUrl.trim()}"

    /** Recorrido completo de la playlist para lo que no se resolvió por streamId indexado --
     * coincidencia por url o por nombre. Con el atajo indexado de [findEntries] delante, esto
     * solo se paga para los canales que de verdad lo necesitan. */
    private suspend fun findEntryInPlaylistScan(
        playlistId: Long,
        playlist: PlaylistEntity,
        channel: PlayerChannelItem
    ): TvGuideChannelEntry? {
        val targetKey = channel.channelId.takeIf { it.isNotBlank() }
            ?.let { ChannelKeyResolver.parseCompositeChannelId(it) }
            ?.second
        val url = channel.streamUrl.trim()
        var found: TvGuideChannelEntry? = null
        playlistRepository.forEachCachedChannel(playlistId, selectedCategoryIds = null) { item ->
            val matchesId = targetKey != null && ChannelKeyResolver.itemKey(item) == targetKey
            val matchesUrl = !matchesId && url.isNotBlank() &&
                LiveStreamUrlResolver.resolveAlternatives(playlist, item).any { it.trim() == url }
            if (matchesId || matchesUrl) {
                found = TvGuideChannelEntry(
                    item = item,
                    playlistId = playlistId,
                    playlistName = playlist.name,
                    categoryKey = TvGuideConstants.ALL_CHANNELS_ID
                )
            }
            // Detenerse en cuanto se encuentra: ver el comentario de forEachCachedChannel -- sin
            // esto, encontrar el canal en el primer lote no evitaba pagar el resto de la playlist.
            found == null
        }
        return found
    }

    /** Igual que antes cuando no se conoce la playlist del canal -- recorre el catálogo completo
     * cacheado (por id primero, luego por url) en vez de una playlist concreta. */
    private suspend fun findEntryWithoutKnownPlaylist(channel: PlayerChannelItem): TvGuideChannelEntry? {
        val allEntries = allChannelEntriesCache.get()
        val byId = if (channel.channelId.isNotBlank()) {
            allEntries.firstOrNull { entry ->
                ChannelKeyResolver.compositeKey(entry.playlistId, entry.item) == channel.channelId
            }
        } else null
        return byId ?: run {
            val url = channel.streamUrl.trim()
            if (url.isBlank()) {
                null
            } else {
                // Cachea la playlist por id (igual que ya hace PlayerZapChannelLoader.loadChannels()):
                // resolver playlistRepository.getPlaylistById() por cada entrada en vez de
                // una vez por lista convertía esta búsqueda en cientos o miles de consultas
                // Room redundantes y secuenciales con catálogos grandes.
                val playlistCache = mutableMapOf<Long, PlaylistEntity?>()
                allEntries.firstOrNull { entry ->
                    val playlist = playlistCache.getOrPut(entry.playlistId) {
                        playlistRepository.getPlaylistById(entry.playlistId)
                    }
                    val urls = LiveStreamUrlResolver.resolveAlternatives(playlist, entry.item)
                    urls.any { it.trim() == url }
                }
            }
        }
    }

    companion object {
        private const val TAG = "PlayerChannelEpgEnricher"
    }
}
