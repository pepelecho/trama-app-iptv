package com.trama.trama.ui.androidtv.epg.data

import com.trama.trama.data.epg.EpgAvailableRange
import com.trama.trama.data.epg.EpgChannelRef
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.ContentType
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

/** Guía EPG canvas, Fase 3: fakes de los puertos con paginación keyset simulada y EPG en memoria. */

fun fakeItem(name: String, tvgId: String? = name) = AnalyzedItem(name = name, type = ContentType.LIVE, url = "http://x/$name", tvgId = tvgId)

fun fakeChannels(prefix: String, count: Int, playlistId: Long = 1L): List<EpgSourceChannel> =
    (0 until count).map { i -> EpgSourceChannel(id = "$playlistId:$prefix$i", name = "$prefix$i", logoUrl = null, playlistId = playlistId, item = fakeItem("$prefix$i")) }

class FakeChannelSource(var channels: List<EpgSourceChannel>) : EpgChannelSource {
    var prepareCalls = 0
    var pageCalls = 0
    val limits = ArrayList<Int>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun prepare() { prepareCalls++ }

    override suspend fun loadPage(categoryId: String, cursor: Any?, limit: Int): EpgSourceChannelPage {
        pageCalls++
        limits += limit
        gate?.await()
        val start = (cursor as Int?) ?: 0
        val end = minOf(start + limit, channels.size)
        val page = if (start >= channels.size) emptyList() else channels.subList(start, end)
        val hasMore = end < channels.size
        return EpgSourceChannelPage(page, if (hasMore) end else null, hasMore)
    }
}

class FakeRefSource(
    /** nombre de ítem → ref; los que no estén no resuelven. */
    var refs: Map<String, EpgChannelRef> = emptyMap(),
    var offsets: Map<String, Long> = emptyMap()
) : EpgRefSource {
    var resolveCalls = 0
    override suspend fun resolve(playlistId: Long, items: List<AnalyzedItem>): List<EpgChannelRef?> {
        resolveCalls++
        return items.map { refs[it.name] }
    }
    override fun offsetMs(playlistId: Long, item: AnalyzedItem): Long = offsets[item.name] ?: 0L
}

/** EPG en memoria: programas por ref; `programsFor` devuelve los que solapan la ventana, ordenados. */
class FakeProgramSource(
    initialVersion: Long = 1L,
    var range: EpgAvailableRange? = null
) : EpgProgramSource {
    override val version = MutableStateFlow(initialVersion)
    val programs = HashMap<EpgChannelRef, MutableList<TvProgram>>()
    var queries = 0
    val queriedWindows = ArrayList<Pair<Long, Long>>()
    var failNext = false
    var gate: CompletableDeferred<Unit>? = null

    fun set(ref: EpgChannelRef, list: List<TvProgram>) { programs[ref] = list.sortedBy { it.startTime }.toMutableList() }

    /** Programas de una hora consecutivos entre [fromMs] y [toMs], títulos `prefix@i`. */
    fun hourly(ref: EpgChannelRef, fromMs: Long, toMs: Long, prefix: String = ref.channelId) {
        val list = ArrayList<TvProgram>()
        var t = fromMs
        var i = 0
        while (t < toMs) { list += TvProgram("$prefix@$i", null, t, t + HOUR); t += HOUR; i++ }
        set(ref, list)
    }

    override suspend fun programsFor(refs: Collection<EpgChannelRef>, windowStartMs: Long, windowEndMs: Long): Map<EpgChannelRef, List<TvProgram>> {
        queries++
        queriedWindows += windowStartMs to windowEndMs
        gate?.await()
        if (failNext) { failNext = false; throw IOException("fallo simulado") }
        val result = HashMap<EpgChannelRef, List<TvProgram>>()
        for (ref in refs) {
            val list = programs[ref] ?: continue
            val hits = list.filter { it.endTime > windowStartMs && it.startTime < windowEndMs }
            if (hits.isNotEmpty()) result[ref] = hits
        }
        return result
    }

    override suspend fun availableRange(sourceIds: Collection<Long>): EpgAvailableRange? = range

    val versionFlow: StateFlow<Long> get() = version
}
