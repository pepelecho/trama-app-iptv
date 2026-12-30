package com.trama.trama.data.repository

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.ChannelLogoResolver
import com.trama.trama.core.util.ChannelOptionsKey
import com.trama.trama.core.util.LiveStreamUrlResolver
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgRoomEngine
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.ui.content.model.TvProgramSchedule
import com.trama.trama.ui.home.HomeLiveTimeFormatter
import com.trama.trama.ui.home.model.HomeSliderItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Slider de canales en vivo del Home.
 * Página canales en streaming (sin snapshot completo) y enriquece EPG como la lista de TV.
 */
class HomeLiveRepository(
    private val tvGuideRepository: TvGuideRepository,
    private val epgResolutionCache: EpgResolutionCache,
    private val playlistRepository: PlaylistRepository,
    private val channelOptionsStore: ChannelOptionsStore,
    private val allChannelEntriesCache: AllChannelEntriesCache
) {

    data class HomeLivePage(
        val items: List<HomeSliderItem>,
        val entries: List<TvGuideChannelEntry>
    )

    private val playlistCache = ConcurrentHashMap<Long, PlaylistEntity?>()

    /**
     * Página 0 rápida: escaneo acotado ([TvGuideRepository.streamHomeChannelEntries], para en
     * cuanto encuentra `limit` canales) en vez de esperar a que el catálogo COMPLETO esté
     * resuelto como exige [loadPageStable]. Es el mismo recorrido exacto que usa
     * [loadPageStable]/[TvGuideRepository.loadAllChannelEntries] por debajo (ambos comparten
     * `collectChannelEntries`), así que el resultado es idéntico al prefijo que produciría la
     * lista completa — no hay riesgo de inconsistencia por usar esta vía más barata, solo para
     * pintar la fila de Inicio al instante en vez de bloquearla con el escaneo completo (que
     * puede tardar varios segundos con catálogos grandes, sobre todo justo tras un cambio de
     * catálogo, cuando nadie lo ha cacheado todavía — ver [AllChannelEntriesCache]). Pensada
     * solo para la primera pantalla del slider (offset 0); para páginas siguientes (scroll) usar
     * [loadPageStable], que si necesita el catálogo completo para no repetir el recorrido en
     * cada página.
     */
    suspend fun loadFirstPageFast(limit: Int, forceRefresh: Boolean = false): HomeLivePage =
        withContext(Dispatchers.IO) {
            if (limit <= 0) return@withContext HomeLivePage(emptyList(), emptyList())
            if (forceRefresh) {
                playlistCache.clear()
            }
            val slice = tvGuideRepository.streamHomeChannelEntries(offset = 0, limit = limit)
            HomeLivePage(items = mapEntries(slice, withEpg = false), entries = slice)
        }

    /**
     * Paginación en profundidad del slider (scroll más allá de la primera página, D-pad en TV o
     * táctil en móvil) — ver [loadFirstPageFast] para la primera página.
     *
     * Pide la ventana directamente a Room ([TvGuideRepository.streamHomeChannelEntries]) en vez de
     * materializar el catálogo completo una vez y trocearlo (lo que hacía antes vía
     * [AllChannelEntriesCache]/[TvGuideRepository.loadAllChannelEntries]). Con catálogos de cientos
     * de miles de canales repartidos en varias listas, materializar todo entero para servir un
     * slider del que el usuario en la práctica solo llega a ver unas pocas docenas de páginas era
     * el propio cuello de botella — nunca terminaba de cargar la primera vez que hacía falta, ni
     * usando el catálogo completo en paralelo entre listas. Esta vía sí repite parte del recorrido
     * en cada página nueva (no hay cursor entre llamadas), pero el coste queda acotado por lo que
     * el usuario ha scrolleado de verdad, no por el tamaño total del catálogo — la reintroducción
     * exacta de ese trade-off, pero solo para el slider: el zapeo del reproductor sigue usando el
     * catálogo completo vía [AllChannelEntriesCache], porque ahí sí hace falta el orden completo.
     */
    suspend fun loadPageStable(
        offset: Int,
        limit: Int,
        forceRefresh: Boolean = false
    ): HomeLivePage = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext HomeLivePage(emptyList(), emptyList())

        if (forceRefresh) {
            playlistCache.clear()
        }

        val slice = tvGuideRepository.streamHomeChannelEntries(
            offset = offset.coerceAtLeast(0),
            limit = limit
        )

        HomeLivePage(
            items = mapEntries(slice, withEpg = false),
            entries = slice
        )
    }

    suspend fun enrichEntries(entries: List<TvGuideChannelEntry>): List<HomeSliderItem> =
        withContext(Dispatchers.IO) {
            if (entries.isEmpty()) return@withContext emptyList()
            mapEntries(entries, withEpg = true)
        }

    /** [allChannelEntriesCache] ya no lo usa este repositorio directamente (ver [loadPageStable]),
     *  pero sigue siendo la caché compartida del catálogo completo para otros consumidores
     *  (zapeo del reproductor, resolución de EPG fuera de guía) — invalidarla aquí también les
     *  llega a ellos. */
    fun invalidateCache() {
        playlistCache.clear()
        allChannelEntriesCache.invalidate()
    }

    private suspend fun mapEntries(
        entries: List<TvGuideChannelEntry>,
        withEpg: Boolean
    ): List<HomeSliderItem> {
        if (entries.isEmpty()) return emptyList()
        if (!withEpg) {
            return entries.map { toSliderItem(it, withEpg = false, epg = null) }
        }

        return withContext(Dispatchers.IO) {
            val epgByEntry = HashMap<TvGuideChannelEntry, EpgRoomEngine.ChannelEpg?>(entries.size)
            entries.groupBy { it.playlistId }.forEach { (playlistId, groupedEntries) ->
                val items = groupedEntries.map { it.item }
                // Un fallo al resolver un lote no debe dejar esos canales "sin intentar": el
                // llamador (HomeFragment) marca epgLoaded=true igualmente con este resultado, así
                // que sin esto cada canal de un lote que falla se reintentaba en cada scroll,
                // sin parar, compitiendo por I/O con la paginación real del slider.
                val epgResults = runCatching {
                    epgResolutionCache.resolveBatch(playlistId = playlistId, items = items)
                }.getOrElse { error ->
                    TramaLog.w(TAG, "Fallo resolviendo EPG en lote para playlist=$playlistId (${items.size} canales)", error)
                    List(items.size) { null }
                }
                groupedEntries.forEachIndexed { index, entry ->
                    epgByEntry[entry] = epgResults.getOrNull(index)
                }
            }
            entries.map { entry ->
                toSliderItem(entry, withEpg = true, epg = epgByEntry[entry])
            }
        }
    }

    private suspend fun toSliderItem(
        entry: TvGuideChannelEntry,
        withEpg: Boolean,
        epg: EpgRoomEngine.ChannelEpg? = null
    ): HomeSliderItem {
        val playlist = playlistFor(entry.playlistId)
        val streamUrls = LiveStreamUrlResolver.resolveAlternatives(playlist, entry.item)
        val channelId = ChannelKeyResolver.compositeKey(entry.playlistId, entry.item)
        val optionsKey = ChannelOptionsKey.build(entry.playlistId, entry.item, streamUrls.firstOrNull())
        val channelName = entry.item.name

        var title = channelName
        var time = ""
        var epgIcon: String? = null

        if (withEpg) {
            epgIcon = epg?.iconUrl
            TvProgramSchedule.programAt(epg?.programs.orEmpty(), System.currentTimeMillis())?.let { program ->
                title = program.name.ifBlank { channelName }
                time = HomeLiveTimeFormatter.formatRange(program.startTime, program.endTime)
            }
        }

        val logo = ChannelLogoResolver.resolve(
            playlistLogo = entry.item.logo,
            epgIconUrl = epgIcon,
            priority = playlist?.logoPriority ?: LogoPriority.PLAYLIST_FIRST
        )

        return HomeSliderItem(
            title = title,
            time = time,
            imageUrl = logo,
            streamUrl = streamUrls.firstOrNull(),
            streamUrlAlternatives = streamUrls.drop(1),
            userAgent = playlist?.userAgent,
            channelId = channelId,
            epgLoaded = withEpg,
            channelName = channelName,
            optionsKey = optionsKey,
            programs = if (withEpg) epg?.programs.orEmpty() else emptyList()
        )
    }

    private suspend fun playlistFor(playlistId: Long): PlaylistEntity? {
        return playlistCache.getOrPut(playlistId) {
            playlistRepository.getPlaylistById(playlistId)
        }
    }

    companion object {
        private const val TAG = "HomeLiveRepository"
        const val SLIDER_PAGE_SIZE = 15
        /** Móvil: scroll táctil, un fling recorre muchos ítems de golpe. Valor original. */
        const val SLIDER_LOAD_MORE_THRESHOLD = 3
        /** TV: cada pulsación de D-pad es un solo paso, así que llegar al límite antes de que la
         * página siguiente termine de cargar era fácil. Con más margen la carga arranca antes y
         * suele estar lista bastante antes de que el usuario llegue a la última tarjeta. */
        const val SLIDER_LOAD_MORE_THRESHOLD_TV = 6
    }
}
