package com.trama.trama.data.repository

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.data.epg.EpgRoomEngine
import com.trama.trama.data.model.playlists.AnalyzedItem
import java.util.concurrent.ConcurrentHashMap

/**
 * Caché compartida de la EPG ya resuelta por canal ([TvEpgService.resolveChannelEpg]/
 * [TvEpgService.resolveChannelsEpg]). El matching canal↔alias y la ventana de programas van
 * por lote en Room ([EpgRoomEngine.resolveChannels]); esta caché evita repetir ese trabajo
 * entre Guía TV, Home y el reproductor mientras no cambie la revisión de ESA playlist
 * ([TvEpgService.revisionFor]).
 *
 * Distingue ventana de lista (`w`) e historial completo (`f`): catch-up no debe reutilizar
 * la ventana corta de las filas de guía.
 */
class EpgResolutionCache(
    private val tvEpgService: TvEpgService
) {
    private data class Cached(val epg: EpgRoomEngine.ChannelEpg?, val revision: Long)

    // Un mapa por playlist (no uno global con la playlist como parte de la clave): la revisión
    // ahora es por playlist (auditoría EPG, "no invalidar todas las playlists por el refresco de
    // una sola"), así que la limpieza al detectar una revisión nueva también debe acotarse a esa
    // playlist -- con un único mapa plano, vaciarlo entero en cuanto CUALQUIER playlist avanzara
    // de revisión habría tirado igualmente lo ya resuelto de todas las demás.
    private val cacheByPlaylist = ConcurrentHashMap<Long, ConcurrentHashMap<String, Cached>>()
    private val lastSeenRevisionByPlaylist = ConcurrentHashMap<Long, Long>()

    private fun cacheFor(playlistId: Long, revision: Long): ConcurrentHashMap<String, Cached> {
        val previous = lastSeenRevisionByPlaylist.put(playlistId, revision)
        if (previous == revision) {
            return cacheByPlaylist.getOrPut(playlistId) { ConcurrentHashMap() }
        }
        val fresh = ConcurrentHashMap<String, Cached>()
        cacheByPlaylist[playlistId] = fresh
        return fresh
    }

    private fun key(item: AnalyzedItem, fullHistory: Boolean) =
        "${ChannelKeyResolver.itemKey(item)}:${if (fullHistory) "f" else "w"}"

    suspend fun resolve(
        playlistId: Long,
        item: AnalyzedItem,
        fullHistory: Boolean = false
    ): EpgRoomEngine.ChannelEpg? {
        val revision = tvEpgService.revisionFor(playlistId)
        val cache = cacheFor(playlistId, revision)
        val cacheKey = key(item, fullHistory)
        cache[cacheKey]?.let { cached -> if (cached.revision == revision) return cached.epg }
        val fresh = tvEpgService.resolveChannelEpg(
            playlistId = playlistId,
            item = item,
            fullHistory = fullHistory
        )
        cache[cacheKey] = Cached(fresh, revision)
        return fresh
    }

    /**
     * Igual que [resolve] en ventana de lista, pero para varios canales de la misma playlist
     * a la vez -- solo pide a Room los que de verdad falten (vía [TvEpgService.resolveChannelsEpg]).
     */
    suspend fun resolveBatch(
        playlistId: Long,
        items: List<AnalyzedItem>
    ): List<EpgRoomEngine.ChannelEpg?> {
        if (items.isEmpty()) return emptyList()
        val revision = tvEpgService.revisionFor(playlistId)
        val cache = cacheFor(playlistId, revision)
        val results = arrayOfNulls<EpgRoomEngine.ChannelEpg>(items.size)
        val missingIndices = mutableListOf<Int>()
        val missingItems = mutableListOf<AnalyzedItem>()
        items.forEachIndexed { index, item ->
            val cached = cache[key(item, fullHistory = false)]
            if (cached != null && cached.revision == revision) {
                results[index] = cached.epg
            } else {
                missingIndices += index
                missingItems += item
            }
        }
        if (missingItems.isNotEmpty()) {
            val fetched = tvEpgService.resolveChannelsEpg(playlistId, missingItems)
            missingIndices.forEachIndexed { fetchedIndex, originalIndex ->
                val epg = fetched.getOrNull(fetchedIndex)
                results[originalIndex] = epg
                cache[key(missingItems[fetchedIndex], fullHistory = false)] = Cached(epg, revision)
            }
        }
        return results.toList()
    }
}
