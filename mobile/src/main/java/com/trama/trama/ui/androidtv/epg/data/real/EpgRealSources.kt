package com.trama.trama.ui.androidtv.epg.data.real

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.data.epg.EpgAvailableRange
import com.trama.trama.data.epg.EpgChannelRef
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.epg.EpgWindowEngine
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.repository.TvEpgService
import com.trama.trama.data.repository.TvGuideChannelCursor
import com.trama.trama.data.repository.TvGuideRepository
import com.trama.trama.ui.androidtv.epg.data.EpgChannelSource
import com.trama.trama.ui.androidtv.epg.data.EpgProgramSource
import com.trama.trama.ui.androidtv.epg.data.EpgRefSource
import com.trama.trama.ui.androidtv.epg.data.EpgSourceChannel
import com.trama.trama.ui.androidtv.epg.data.EpgSourceChannelPage
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Guía EPG canvas, Fase 3: adaptadores REALES de los puertos sobre la capa de datos validada. Son
 * passthroughs finos: no duplican lógica, no tocan Room, y llevan el trabajo de CPU fuera del hilo
 * principal. Instrumentación con el evento `EPG3` para las pruebas de dispositivo.
 */

class TvGuideChannelSourceAdapter(private val repository: TvGuideRepository) : EpgChannelSource {

    override suspend fun prepare() {
        repository.loadStructure(forceRefresh = false)
    }

    override suspend fun loadPage(categoryId: String, cursor: Any?, limit: Int): EpgSourceChannelPage = withContext(Dispatchers.Default) {
        val startedAt = EpgMetrics.now()
        val page = repository.loadChannelsPage(categoryId, cursor as TvGuideChannelCursor?, limit)
        val channels = page.entries.map { entry ->
            EpgSourceChannel(
                id = ChannelKeyResolver.compositeKey(entry.playlistId, entry.item),
                name = entry.item.name,
                logoUrl = entry.item.logo,
                playlistId = entry.playlistId,
                item = entry.item
            )
        }
        EpgMetrics.log("EPG3", EpgMetrics.elapsedMs(startedAt), "phase" to "loadPage", "category" to categoryId, "fetched" to channels.size, "hasMore" to page.hasMore)
        EpgSourceChannelPage(channels, page.nextCursor, page.hasMore)
    }
}

class TvEpgRefSourceAdapter(private val service: TvEpgService) : EpgRefSource {

    override suspend fun resolve(playlistId: Long, items: List<AnalyzedItem>): List<EpgChannelRef?> = withContext(Dispatchers.Default) {
        val startedAt = EpgMetrics.now()
        val resolved = service.resolveChannelRefs(playlistId, items).map { r -> r?.let { EpgChannelRef(it.sourceId, it.channelId) } }
        EpgMetrics.log("EPG3", EpgMetrics.elapsedMs(startedAt), "phase" to "resolveRefs", "playlist" to playlistId, "items" to items.size, "resolved" to resolved.count { it != null })
        resolved
    }

    override fun offsetMs(playlistId: Long, item: AnalyzedItem): Long = service.channelEpgOffsetMs(playlistId, item)
}

class EpgWindowProgramSourceAdapter(private val engine: EpgWindowEngine) : EpgProgramSource {

    override suspend fun programsFor(refs: Collection<EpgChannelRef>, windowStartMs: Long, windowEndMs: Long): Map<EpgChannelRef, List<TvProgram>> {
        val startedAt = EpgMetrics.now()
        val result = engine.programsFor(refs, windowStartMs, windowEndMs)
        EpgMetrics.log("EPG3", EpgMetrics.elapsedMs(startedAt), "phase" to "programsFor", "refs" to refs.size, "block" to windowStartMs, "programs" to result.values.sumOf { it.size })
        return result
    }

    override suspend fun availableRange(sourceIds: Collection<Long>): EpgAvailableRange? {
        val startedAt = EpgMetrics.now()
        val range = engine.availableRange(sourceIds)
        EpgMetrics.log("EPG3", EpgMetrics.elapsedMs(startedAt), "phase" to "availableRange", "sources" to sourceIds.size, "range" to range?.toString())
        return range
    }

    override val version: StateFlow<Long> get() = engine.version
}
