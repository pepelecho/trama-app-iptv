package com.trama.trama.data.repository

import com.trama.trama.core.util.CatchupSupport
import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.ChannelLogoResolver
import com.trama.trama.core.util.ChannelOptionsKey
import com.trama.trama.core.util.LiveStreamUrlResolver
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.dao.SportsConfigDao
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.local.entities.SportsCacheMetaEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.model.playlists.displayLabel
import com.trama.trama.data.model.playlists.orderCategoriesBySavedIds
import com.trama.trama.data.model.sports.SportsChannelCategoryOption
import com.trama.trama.data.model.sports.SportsChannelDefaults
import com.trama.trama.data.model.sports.SportsChannelOption
import com.trama.trama.data.model.sports.SportsChannelSelection
import com.trama.trama.data.model.sports.SportsChannelSelectionCodec
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.content.model.TvProgramSchedule
import com.trama.trama.ui.home.HomeLiveTimeFormatter
import com.trama.trama.ui.home.model.HomeSliderItem
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SportsChannelsRepository(
    private val playlistRepository: PlaylistRepository,
    private val configDao: SportsConfigDao,
    private val tvEpgService: TvEpgService,
    private val applicationScope: CoroutineScope
) {
    data class SportsSliderPage(
        val items: List<HomeSliderItem>,
        val entries: List<TvGuideChannelEntry>
    )

    companion object {
        private const val TAG = "SportsChannelsRepository"
    }

    @Volatile
    private var cachedSliderPage: SportsSliderPage? = null

    @Volatile
    private var cachedCategoryOptions: List<SportsChannelCategoryOption>? = null

    // ConcurrentHashMap: estas cachés se leen y escriben desde varias corrutinas a la vez
    // (Ajustes, carrusel de Inicio, reproductor, reconciliación en segundo plano) en el pool
    // de hilos de Dispatchers.IO. Con un HashMap normal, un clear() concurrente con un put()
    // durante un redimensionamiento interno puede corromper el mapa y dejar la corrutina que
    // lo usa bloqueada para siempre, lo que deja la pantalla de Ajustes > Deportes sin datos.
    private val playlistCache = java.util.concurrent.ConcurrentHashMap<Long, PlaylistEntity>()
    private val channelEntryCache = java.util.concurrent.ConcurrentHashMap<String, TvGuideChannelEntry>()

    private val selectionReconcileMutex = Mutex()
    private var selectionReconcileJob: Job? = null

    fun peekSliderPage(): SportsSliderPage? = cachedSliderPage

    fun invalidateCaches() {
        cachedSliderPage = null
        cachedCategoryOptions = null
        channelEntryCache.clear()
        playlistCache.clear()
    }

    fun invalidateCategoryCache() {
        cachedCategoryOptions = null
    }

    fun invalidateSliderCache() {
        cachedSliderPage = null
    }

    suspend fun loadCategoriesForSettings(): List<SportsChannelCategoryOption> =
        withContext(Dispatchers.IO) {
            buildCategoryOptions()
        }

    /**
     * Devuelve la selección guardada, filtrada a las categorías/canales visibles ahora mismo
     * (p. ej. porque su playlist está desactivada momentáneamente). Este filtrado es solo para
     * uso inmediato (slider, reproductor) y NUNCA persiste el recorte: si se guardara aquí, una
     * playlist desactivada temporalmente borraría para siempre su selección. La limpieza
     * definitiva de claves que ya no existen la hace [reconcileSelectionWithPlaylists], que solo
     * se dispara cuando las playlists cambian de verdad (alta/baja/edición/refresco).
     */
    suspend fun getSavedSelection(
        categories: List<SportsChannelCategoryOption>
    ): SportsChannelSelection = withContext(Dispatchers.IO) {
        val raw = configDao.getCacheMeta()?.selectedChannelsJson
        val saved = SportsChannelSelectionCodec.decode(raw)
        if (saved.selectedChannelKeys.isEmpty()) {
            // Solo se aplican los canales por defecto cuando NUNCA se ha guardado nada (o lo
            // guardado no se puede leer). Una selección guardada VACÍA es una decisión del usuario
            // ("Seleccionar todos" desactivado en la última categoría) y se respeta; antes se
            // sustituía por los defaults en la siguiente lectura y era imposible deseleccionar.
            val explicitlyEmpty = isExplicitSelection(raw)
            return@withContext if (categories.isEmpty() || explicitlyEmpty) saved else ensureDefaultSelection(categories)
        }
        if (categories.isEmpty()) return@withContext saved

        val validKeys = categories.flatMap { category -> category.channels.map { it.key } }.toSet()
        val matchingKeys = saved.selectedChannelKeys.intersect(validKeys)
        if (matchingKeys == saved.selectedChannelKeys) saved else saved.copy(selectedChannelKeys = matchingKeys)
    }

    /**
     * Reconcilia la selección persistida con el estado real de las playlists: conserva los
     * canales cuya playlist y stream siguen existiendo (aunque la playlist esté desactivada o
     * excluida de TV en este momento) y solo elimina los que pertenecen a una playlist borrada o
     * a un canal que ya no está en su caché de contenido. No selecciona nada nuevo: las
     * categorías/canales añadidos por una playlist nueva quedan disponibles para que el usuario
     * los marque, pero no se autoseleccionan.
     */
    fun scheduleReconcileSelection() {
        selectionReconcileJob?.cancel()
        selectionReconcileJob = applicationScope.launch {
            runCatching { reconcileSelectionWithPlaylists() }
                .onFailure { TramaLog.w(TAG, "No se pudo reconciliar la selección de canales deportivos", it) }
        }
    }

    suspend fun reconcileSelectionWithPlaylists() = withContext(Dispatchers.IO) {
        selectionReconcileMutex.withLock {
            val saved = readSavedSelection()
            if (saved.selectedChannelKeys.isEmpty()) return@withLock

            val keysByPlaylist = saved.selectedChannelKeys.mapNotNull { key ->
                ChannelKeyResolver.parseCompositeChannelId(key)?.let { (playlistId, _) -> key to playlistId }
            }.groupBy({ it.second }, { it.first })

            val retainedKeys = mutableSetOf<String>()
            keysByPlaylist.forEach { (playlistId, keysForPlaylist) ->
                val playlist = playlistRepository.getPlaylistById(playlistId) ?: return@forEach
                // Primera importación sin terminar (`lastUpdate == null`, ver PlaylistRefreshService):
                // sus canales se van escribiendo a la vista y aún no están todos. Contra ese catálogo
                // a medias no se descarta nada.
                if (playlist.lastUpdate == null) {
                    retainedKeys += keysForPlaylist
                    return@forEach
                }

                val currentKeys = mutableSetOf<String>()
                playlistRepository.forEachCachedChannel(playlistId, selectedCategoryIds = null) { item ->
                    currentKeys += ChannelKeyResolver.compositeKey(playlistId, item)
                    true
                }
                retainedKeys += keysForPlaylist.filter { it in currentKeys }
            }

            if (retainedKeys != saved.selectedChannelKeys) {
                saveSelection(saved.copy(selectedChannelKeys = retainedKeys))
            }
        }
    }

    suspend fun saveSelection(selection: SportsChannelSelection) = withContext(Dispatchers.IO) {
        val meta = configDao.getCacheMeta() ?: SportsCacheMetaEntity()
        configDao.upsertCacheMeta(
            meta.copy(selectedChannelsJson = SportsChannelSelectionCodec.encode(selection))
        )
        invalidateSliderCache()
    }

    /**
     * Guarda los cambios hechos en la pantalla de ajustes, que solo conoce las categorías
     * actualmente visibles (playlists activas con TV incluida). Sustituye únicamente esa
     * porción de la selección persistida y conserva intactas las claves de categorías/playlists
     * no visibles en este momento (p. ej. una playlist desactivada temporalmente), para no
     * borrarlas por el simple hecho de que el usuario haya tocado un checkbox mientras esa
     * playlist estaba fuera de la vista.
     */
    suspend fun saveVisibleSelection(
        visibleCategories: List<SportsChannelCategoryOption>,
        visibleSelection: SportsChannelSelection
    ) = withContext(Dispatchers.IO) {
        val visibleKeys = visibleCategories.flatMap { category -> category.channels.map { it.key } }.toSet()
        val current = readSavedSelection()
        val merged = (current.selectedChannelKeys - visibleKeys) +
            (visibleSelection.selectedChannelKeys intersect visibleKeys)
        saveSelection(current.copy(selectedChannelKeys = merged))
    }

    suspend fun loadSliderItems(): List<HomeSliderItem> = withContext(Dispatchers.IO) {
        loadSliderPage().items
    }

    suspend fun loadSliderPage(): SportsSliderPage = withContext(Dispatchers.IO) {
        cachedSliderPage?.let { return@withContext it }

        var categories = buildCategoryOptions()
        if (categories.isEmpty()) return@withContext SportsSliderPage(emptyList(), emptyList())

        val selection = getSavedSelection(categories)
        if (selection.selectedChannelKeys.isEmpty()) {
            return@withContext SportsSliderPage(emptyList(), emptyList())
        }

        ensureChannelEntryCache(categories)
        categories = buildCategoryOptions()
        if (categories.isEmpty()) return@withContext SportsSliderPage(emptyList(), emptyList())

        val entries = mutableListOf<TvGuideChannelEntry>()
        val items = mutableListOf<HomeSliderItem>()
        categories.forEach { category ->
            category.channels
                .filter { selection.isChannelSelected(it.key) }
                .forEach { channel ->
                    // Si no hay entrada en la caché para este canal, `ensureChannelEntryCache()`
                    // ya intentó reconstruirla justo antes de este bucle (líneas 200-201); a estas
                    // alturas es un caso realmente huérfano (canal borrado de la playlist), no algo
                    // que deba resolverse descartando el canal en cada carga.
                    val entry = channelEntryCache[channel.key] ?: return@forEach
                    entries += entry
                    items += toSliderItem(
                        entry = entry,
                        channelId = channel.key,
                        withEpg = false
                    )
                }
        }
        SportsSliderPage(items = items, entries = entries).also { cachedSliderPage = it }
    }

    suspend fun enrichSliderEntries(entries: List<TvGuideChannelEntry>): List<HomeSliderItem> =
        withContext(Dispatchers.IO) {
            if (entries.isEmpty()) return@withContext emptyList()
            coroutineScope {
                entries.map { entry ->
                    async {
                        toSliderItem(
                            entry = entry,
                            channelId = ChannelKeyResolver.compositeKey(entry.playlistId, entry.item),
                            withEpg = true
                        )
                    }
                }.awaitAll()
            }
        }

    suspend fun loadPlayerChannels(): List<PlayerChannelItem> = withContext(Dispatchers.IO) {
        val categories = buildCategoryOptions()
        if (categories.isEmpty()) return@withContext emptyList()

        val selection = getSavedSelection(categories)
        if (selection.selectedChannelKeys.isEmpty()) return@withContext emptyList()

        ensureChannelEntryCache(categories)

        buildCategoryOptions().flatMap { category ->
            category.channels
                .filter { selection.isChannelSelected(it.key) }
                .mapNotNull { channel ->
                    toPlayerChannelItem(category, channel)
                }
        }
    }

    private suspend fun buildCategoryOptions(): List<SportsChannelCategoryOption> {
        cachedCategoryOptions?.let { return it }

        val playlists = playlistRepository.getEnabledPlaylists().filter { it.includeTv }
        if (playlists.isEmpty()) return emptyList()

        val multiPlaylist = playlists.size >= 2
        val options = buildList {
            playlists.forEach { playlist ->
                val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
                val availableCategories = availableLiveCategories(stored, playlist.id)
                val selectedIds = effectiveSelectedCategoryIds(stored, availableCategories)
                if (selectedIds.isEmpty()) return@forEach

                val orderedCategories = orderCategoriesBySavedIds(
                    availableCategories,
                    stored.liveOrder()
                ).filter { it.id in selectedIds }
                if (orderedCategories.isEmpty()) return@forEach

                val buckets = loadChannelBuckets(playlist.id, orderedCategories)

                orderedCategories.forEach { category ->
                    val optionKey = categoryKey(playlist.id, category.id)
                    val channels = channelsForCategory(
                        playlist = playlist,
                        category = category,
                        categoryKey = optionKey,
                        buckets = buckets
                    )
                    if (channels.isEmpty()) return@forEach
                    add(
                        SportsChannelCategoryOption(
                            key = optionKey,
                            playlistId = playlist.id,
                            categoryId = category.id,
                            name = category.displayName(multiPlaylist, playlist.name),
                            playlistName = playlist.name,
                            channels = channels
                        )
                    )
                }
            }
        }
        if (options.isNotEmpty()) {
            cachedCategoryOptions = options
        }
        return options
    }

    private suspend fun ensureChannelEntryCache(categories: List<SportsChannelCategoryOption>) {
        val hasMissingEntries = categories.any { category ->
            category.channels.any { channel -> !channelEntryCache.containsKey(channel.key) }
        }
        if (!hasMissingEntries) return

        cachedCategoryOptions = null
        channelEntryCache.clear()
        playlistCache.clear()
        buildCategoryOptions()
    }

    /**
     * Recorre el fichero de caché de la playlist UNA sola vez y agrupa sus canales por
     * categoryId y groupTitle. Antes se re-parseaba el fichero completo una vez por categoría
     * (O(categorías × fichero)); con listas grandes y cientos de categorías eso tardaba minutos
     * y dejaba la pantalla de Deportes en blanco tras cada cambio de playlist.
     */
    private suspend fun loadChannelBuckets(
        playlistId: Long,
        categories: List<PlaylistCategoryItem>
    ): Map<String, List<IndexedValue<AnalyzedItem>>> {
        val filterKeys = buildSet {
            categories.forEach { category ->
                add(category.id)
                category.name.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
        val buckets = HashMap<String, MutableList<IndexedValue<AnalyzedItem>>>()
        var itemIndex = 0
        playlistRepository.forEachCachedChannel(playlistId, filterKeys) { item ->
            val indexed = IndexedValue(itemIndex++, item)
            val itemCategoryId = item.categoryId?.trim().orEmpty()
            val itemGroup = item.groupTitle?.trim().orEmpty()
            if (itemCategoryId.isNotEmpty() && itemCategoryId in filterKeys) {
                buckets.getOrPut(itemCategoryId) { mutableListOf() }.add(indexed)
            }
            if (itemGroup.isNotEmpty() && itemGroup != itemCategoryId && itemGroup in filterKeys) {
                buckets.getOrPut(itemGroup) { mutableListOf() }.add(indexed)
            }
            true
        }
        return buckets
    }

    private fun channelsForCategory(
        playlist: PlaylistEntity,
        category: PlaylistCategoryItem,
        categoryKey: String,
        buckets: Map<String, List<IndexedValue<AnalyzedItem>>>
    ): List<SportsChannelOption> {
        val byId = buckets[category.id].orEmpty()
        val name = category.name.trim()
        val byName = if (name.isNotEmpty() && name != category.id) buckets[name].orEmpty() else emptyList()
        val merged = if (byName.isEmpty()) {
            byId
        } else {
            (byId + byName).distinctBy { it.index }.sortedBy { it.index }
        }
        return merged.map { (_, item) ->
            val key = ChannelKeyResolver.compositeKey(playlist.id, item)
            channelEntryCache[key] = TvGuideChannelEntry(
                item = item,
                playlistId = playlist.id,
                playlistName = playlist.name,
                categoryKey = categoryKey
            )
            val optionsKey = ChannelOptionsKey.build(playlist.id, item, resolvedUrl = null)
            SportsChannelOption(
                key = key,
                name = item.name,
                logoUrl = item.logo.orEmpty(),
                optionsKey = optionsKey
            )
        }
    }

    /**
     * Nunca devuelve null por no poder resolver la URL — igual que
     * [HomeLiveRepository.toSliderItem]: el canal se muestra igualmente (tocarlo sin URL válida
     * ya se maneja en [com.trama.trama.ui.fragments.SportsFragment.playSportsChannel], como en Inicio). Descartar el canal
     * aquí lo hacía desaparecer del slider en vez de solo quedar sin reproducción.
     */
    private suspend fun toSliderItem(
        entry: TvGuideChannelEntry,
        channelId: String,
        withEpg: Boolean
    ): HomeSliderItem {
        val playlist = playlistFor(entry.playlistId)
        val streamUrls = LiveStreamUrlResolver.resolveAlternatives(playlist, entry.item)
        val optionsKey = ChannelOptionsKey.build(entry.playlistId, entry.item, streamUrls.firstOrNull())
        val channelName = entry.item.name

        var title = channelName
        var time = ""
        var epgIcon: String? = null

        var programs = emptyList<TvProgram>()
        if (withEpg) {
            val epg = tvEpgService.resolveChannelEpg(
                playlistId = entry.playlistId,
                item = entry.item
            )
            epgIcon = epg?.iconUrl
            programs = epg?.programs.orEmpty()
            TvProgramSchedule.programAt(programs, System.currentTimeMillis())?.let { program ->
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
            imageUrl = logo.ifBlank { entry.item.logo.orEmpty() },
            streamUrl = streamUrls.firstOrNull()?.trim(),
            streamUrlAlternatives = streamUrls.drop(1),
            userAgent = playlist?.userAgent,
            channelId = channelId,
            epgLoaded = withEpg,
            channelName = channelName,
            optionsKey = optionsKey,
            programs = programs
        )
    }

    private suspend fun toPlayerChannelItem(
        category: SportsChannelCategoryOption,
        channel: SportsChannelOption
    ): PlayerChannelItem? {
        val entry = channelEntryCache[channel.key] ?: return null
        val playlist = playlistFor(category.playlistId)
        val streamUrls = LiveStreamUrlResolver.resolveAlternatives(playlist, entry.item)
        val streamUrl = streamUrls.firstOrNull()?.trim().orEmpty()
        if (streamUrl.isBlank()) return null

        val logo = ChannelLogoResolver.resolve(
            playlistLogo = entry.item.logo,
            epgIconUrl = null,
            priority = playlist?.logoPriority ?: LogoPriority.PLAYLIST_FIRST
        )

        return PlayerChannelItem(
            channelId = channel.key,
            title = entry.item.name,
            streamUrl = streamUrl,
            streamUrlAlternatives = streamUrls.drop(1),
            userAgent = playlist?.userAgent,
            logoUrl = logo.ifBlank { channel.logoUrl },
            hasCatchup = CatchupSupport.channelHasCatchup(playlist, entry.item),
            playlistId = category.playlistId,
            streamId = entry.item.streamId,
            optionsKey = channel.optionsKey
        )
    }

    private suspend fun readSavedSelection(): SportsChannelSelection {
        val meta = configDao.getCacheMeta()
        return SportsChannelSelectionCodec.decode(meta?.selectedChannelsJson)
    }

    /** `true` si hay una selección guardada legible (aunque esté vacía), `false` si nunca se guardó o está corrupta. */
    private fun isExplicitSelection(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        return runCatching { org.json.JSONObject(raw).optJSONArray("channels") != null }.getOrDefault(false)
    }

    private suspend fun ensureDefaultSelection(
        categories: List<SportsChannelCategoryOption>
    ): SportsChannelSelection {
        val defaultSelection = SportsChannelDefaults.defaultSelection(categories)
        if (defaultSelection.selectedChannelKeys.isNotEmpty()) {
            saveSelection(defaultSelection)
        }
        return defaultSelection
    }

    private suspend fun playlistFor(playlistId: Long): PlaylistEntity? {
        return playlistCache.getOrPut(playlistId) {
            playlistRepository.getPlaylistById(playlistId)
        }
    }

    private fun categoryKey(playlistId: Long, categoryId: String): String = "$playlistId:$categoryId"

    private suspend fun availableLiveCategories(
        stored: StoredCategorySelection,
        playlistId: Long
    ): List<PlaylistCategoryItem> {
        if (stored.catalog.live.isNotEmpty()) return stored.catalog.live
        return playlistRepository.loadCategoriesForKind(playlistId, CategoryKind.LIVE)
    }

    private fun effectiveSelectedCategoryIds(
        stored: StoredCategorySelection,
        available: List<PlaylistCategoryItem>
    ): Set<String> {
        if (available.isEmpty()) return emptySet()

        val selection = stored.selection.live
        val displayOrder = stored.displayOrder.live

        if (selection.isEmpty() && displayOrder.isEmpty()) {
            return available.map { it.id }.toSet()
        }
        if (selection.isEmpty()) return emptySet()

        val availableIds = available.map { it.id }.toSet()
        return selection.filter { it in availableIds }.toSet()
    }

    private fun PlaylistCategoryItem.displayName(
        multiPlaylist: Boolean,
        playlistName: String
    ): String {
        val categoryName = displayLabel()
        if (!multiPlaylist) return categoryName
        return "$categoryName ($playlistName)"
    }
}
