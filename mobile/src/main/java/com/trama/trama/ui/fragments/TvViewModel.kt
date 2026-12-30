package com.trama.trama.ui.fragments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.core.util.ChannelLogoResolver
import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.core.util.CatchupSupport
import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.ChannelOptionsKey
import com.trama.trama.core.util.LiveStreamUrlResolver
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.model.tv.TvGuideCategory
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.data.model.tv.TvGuideStructure
import com.trama.trama.data.repository.EpgResolutionCache
import com.trama.trama.data.repository.PlaylistCatalogInvalidator
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.data.repository.PlaylistUpdateCoordinator
import com.trama.trama.data.repository.TvEpgService
import com.trama.trama.data.repository.TvGuideChannelCursor
import com.trama.trama.data.repository.TvGuideRepository
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.player.model.ActiveChannelState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TvViewModel(
    private val tvGuideRepository: TvGuideRepository,
    private val tvEpgService: TvEpgService,
    private val epgResolutionCache: EpgResolutionCache,
    private val playlistRepository: PlaylistRepository,
    private val catalogInvalidator: PlaylistCatalogInvalidator,
    private val channelOptionsStore: ChannelOptionsStore,
    private val playlistUpdateCoordinator: PlaylistUpdateCoordinator
) : ViewModel() {

    data class UiState(
        val structure: TvGuideStructure? = null,
        val categories: List<TvGuideCategory> = emptyList(),
        val selectedCategoryId: String = TvGuideConstants.ALL_CHANNELS_ID,
        val channels: List<TvChannel> = emptyList(),
        val isLoadingGuide: Boolean = false,
        val isLoadingMore: Boolean = false,
        val hasMoreChannels: Boolean = false,
        val isEmpty: Boolean = false,
        val accessError: Boolean = false,
        val isSyncing: Boolean = false,
        /** Un solo uso: canal al que la lista debe desplazarse (el último reproducido). La vista
         *  lo consume con [onRevealConsumed]. */
        val revealChannelId: String? = null
    )

    private val _uiState = MutableStateFlow(UiState(isLoadingGuide = true))
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val playlistCache = mutableMapOf<Long, PlaylistEntity?>()
    private val channelStates = linkedMapOf<String, TvChannel>()
    /** Solo lo que ya se ha pedido a Room para la categoría actual — nunca la categoría entera de golpe. */
    private val loadedEntries = mutableListOf<TvGuideChannelEntry>()
    private var currentCategoryId: String = TvGuideConstants.ALL_CHANNELS_ID
    private var hasMoreFromRepo = false
    /** Trama (H1): cursor opaco para pedir la siguiente página -- ver
     *  `TvGuideRepository.loadChannelsPage`. Nunca se interpreta aquí, solo se guarda y reenvía. */
    private var nextChannelCursor: TvGuideChannelCursor? = null
    private var enrichJob: Job? = null
    private var categoryJob: Job? = null
    private var reloadJob: Job? = null
    private var lastHandledRevision = -1L
    private var guideOpenedAt: Long? = null

    // Trama (H4, aislado de H1/H2): ver EpgRevisionEnrichGate -- antes, una revisión "EPG READY"
    // que llegaba mientras `loadedEntries` estaba vacío se descartaba sin más, y como
    // `indexRevisions` es un StateFlow que solo emite en cambios reales, podía perderse para
    // siempre. El estado de esa corrección vive en esta clase pura (testeable sin Robolectric).
    private val enrichRevisionGate = EpgRevisionEnrichGate()

    init {
        viewModelScope.launch {
            catalogInvalidator.revision.collect { revision ->
                if (revision <= lastHandledRevision) return@collect
                lastHandledRevision = revision
                reloadGuide(forceRefresh = true)
            }
        }
        viewModelScope.launch {
            playlistUpdateCoordinator.initialSyncInProgress.collect { inProgress ->
                _uiState.update { it.copy(isSyncing = inProgress) }
            }
        }
        viewModelScope.launch {
            tvEpgService.indexRevisions.collect { revision ->
                enrichRevisionGate.onRevisionEmitted(revision, loadedEntries.isNotEmpty())?.let { toApply ->
                    forceEnrichInitialChannels(toApply)
                }
            }
        }
    }

    /** Fuerza volver a resolver la EPG de los primeros [TvGuideConstants.EPG_INITIAL_ENRICH_COUNT]
     *  canales ya cargados -- misma acción que antes se hacía inline en el `collect` de
     *  `indexRevisions`, ahora también reutilizable desde `startCategory()` para aplicar una
     *  revisión que hubiera quedado pendiente ([EpgRevisionEnrichGate.consumePendingRevision]).
     *  El llamador ya decidió (vía [EpgRevisionEnrichGate]) que esta revisión es nueva de verdad. */
    private fun forceEnrichInitialChannels(revision: Long) {
        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            val end = minOf(
                loadedEntries.size - 1,
                TvGuideConstants.EPG_INITIAL_ENRICH_COUNT - 1
            )
            if (end >= 0) {
                enrichEpgIndices(0..end, force = true)
            }
        }
    }

    fun reloadGuide(forceRefresh: Boolean = true) {
        reloadJob?.cancel()
        guideOpenedAt = EpgMetrics.now()
        reloadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingGuide = true, isEmpty = false, accessError = false) }

            if (forceRefresh) {
                enrichJob?.cancel()
                categoryJob?.cancel()
                playlistCache.clear()
                tvGuideRepository.invalidateCache()
                resetCategoryState()
            }

            val revisionAtStart = catalogInvalidator.currentRevision()
            val structureStart = EpgMetrics.now()
            val structure = try {
                withContext(Dispatchers.IO) {
                    tvGuideRepository.loadStructure(forceRefresh = forceRefresh)
                }
            } catch (e: Exception) {
                TramaLog.w(TAG, "Error al cargar guía TV", e)
                null
            }
            EpgMetrics.log(
                "guideStructure", EpgMetrics.elapsedMs(structureStart),
                "phase" to "loadStructure",
                "forceRefresh" to forceRefresh, "found" to (structure != null)
            )
            if (revisionAtStart != catalogInvalidator.currentRevision()) {
                // Otra invalidación llegó mientras cargábamos: en el caso normal, esa nueva
                // revisión ya canceló este job y arrancó el suyo propio (reloadJob?.cancel() al
                // principio de esta función) - pero si esta corrutina llegó a completar
                // loadStructure() justo antes de que esa cancelación surtiera efecto, quedarse
                // aquí sin más dejaba isLoadingGuide=true colgado para siempre (la guía TV no se
                // actualizaba nunca). Forzamos explícitamente una recarga con la revisión actual
                // en vez de confiar en que ya hay una en camino.
                guideOpenedAt = null
                reloadGuide(forceRefresh = true)
                return@launch
            }

            if (structure == null || structure.categories.isEmpty()) {
                guideOpenedAt = null
                resetCategoryState()
                _uiState.value = UiState(
                    isEmpty = true,
                    accessError = structure == null || hasInaccessibleTvPlaylist(),
                    isSyncing = _uiState.value.isSyncing
                )
                return@launch
            }

            val hasAnyChannel = withContext(Dispatchers.IO) {
                tvGuideRepository.loadChannelsPage(TvGuideConstants.ALL_CHANNELS_ID, null, 1).entries.isNotEmpty()
            }
            if (!hasAnyChannel) {
                guideOpenedAt = null
                resetCategoryState()
                _uiState.value = UiState(
                    isEmpty = true,
                    accessError = hasInaccessibleTvPlaylist(),
                    isSyncing = _uiState.value.isSyncing
                )
                return@launch
            }

            val keptId = structure.categories
                .firstOrNull { it.id == _uiState.value.selectedCategoryId }
                ?.id
                ?: TvGuideConstants.ALL_CHANNELS_ID
            // Pantalla recién mostrada con un canal activo: abre en SU grupo (ver [alignToActiveChannel]).
            val selectedId = if (pendingActiveReveal) {
                ActiveChannelListAlign.targetCategory(keptId, structure.categories.map { it.id })
            } else {
                keptId
            }

            _uiState.update {
                it.copy(
                    structure = structure,
                    categories = structure.categories,
                    selectedCategoryId = selectedId,
                    isLoadingGuide = false,
                    isEmpty = false
                )
            }
            startCategory(selectedId)
        }
    }

    fun selectCategory(categoryId: String) {
        if (ActiveChannelListAlign.isRedundantSelection(_uiState.value.selectedCategoryId, categoryId)) return
        selectCategory(categoryId, fromAlign = false)
    }

    private fun selectCategory(categoryId: String, fromAlign: Boolean) {
        // El usuario elige otro grupo a mano: ya no se le recoloca en el último canal.
        if (!fromAlign) {
            pendingActiveReveal = false
        }
        val structure = _uiState.value.structure ?: return
        if (!structure.categories.any { it.id == categoryId }) return
        _uiState.update { it.copy(selectedCategoryId = categoryId) }
        startCategory(categoryId)
    }

    /** Hay que abrir la lista en el último canal reproducido y en su grupo. */
    private var pendingActiveReveal = false
    private var revealExtraPages = 0
    /** Canales bloqueados por control parental: el bloqueado nunca se muestra como «el último». */
    private var blockedChannelKeys: Set<String> = emptySet()

    fun setBlockedChannelKeys(keys: Set<String>) {
        blockedChannelKeys = keys
    }


    /**
     * La pantalla «TV» vuelve a verse (al salir del reproductor): muestra el grupo desde
     * el que se ve el último canal y lo localiza en la lista, pidiendo páginas hasta alcanzarlo
     * ([ActiveChannelListAlign]). La vista recibe la posición en [UiState.revealChannelId]. Si la guía
     * aún no está cargada, se aplica en cuanto lo esté ([reloadGuide]).
     */
    fun alignToActiveChannel() {
        if (ActiveChannelState.channel.value == null) return
        pendingActiveReveal = true
        revealExtraPages = 0
        val state = _uiState.value
        val structure = state.structure ?: return
        val target = ActiveChannelListAlign.targetCategory(state.selectedCategoryId, structure.categories.map { it.id })
        if (target != state.selectedCategoryId) selectCategory(target, fromAlign = true) else tryRevealActive()
    }

    fun onRevealConsumed() {
        _uiState.update { it.copy(revealChannelId = null) }
    }

    private fun tryRevealActive() {
        if (!pendingActiveReveal) return
        val channels = _uiState.value.channels
        val raw = ActiveChannelListAlign.indexOfActive(channels)
        val index = ActiveChannelListAlign.indexOfEffective(channels, blockedChannelKeys)
        // Canal activo bloqueado y su «siguiente sin bloquear» solo se alcanza dando la vuelta a lo
        // cargado: si quedan páginas, el siguiente real puede estar en la próxima.
        val wrapped = raw >= 0 && index in 0 until raw
        val canLoadMore = hasMoreFromRepo && revealExtraPages < ActiveChannelListAlign.MAX_EXTRA_PAGES
        when {
            index >= 0 && !(wrapped && canLoadMore) -> {
                pendingActiveReveal = false
                _uiState.update { it.copy(revealChannelId = channels[index].id) }
            }
            ActiveChannelListAlign.shouldLoadMore(channels, hasMoreFromRepo, revealExtraPages) || (wrapped && canLoadMore) -> {
                revealExtraPages++
                viewModelScope.launch { appendNextBatch() }
            }
            else -> pendingActiveReveal = false
        }
    }

    fun loadMoreChannels() {
        if (_uiState.value.isLoadingMore || !hasMoreFromRepo) return
        viewModelScope.launch { appendNextBatch() }
    }

    fun enrichVisibleRange(firstVisible: Int, lastVisible: Int) {
        if (loadedEntries.isEmpty()) return
        val start = firstVisible.coerceAtLeast(0)
        val end = minOf(
            lastVisible + TvGuideConstants.EPG_ENRICH_AHEAD,
            loadedEntries.size - 1
        )
        if (start > end) return

        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            enrichEpgIndices(start..end)
        }
    }

    fun enrichChannel(targetChannelId: String) {
        if (loadedEntries.isEmpty()) return
        val index = loadedEntries.indexOfFirst { ChannelKeyResolver.compositeKey(it.playlistId, it.item) == targetChannelId }
        if (index < 0) return
        val existing = channelStates[targetChannelId] ?: return
        if (existing.epgLoaded) return

        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            enrichEpgIndices(index..index)
        }
    }

    /**
     * Historial completo retenido en disco para un canal (sin recortar a ninguna ventana de
     * tiempo): lo que usa el diálogo de programación para su vista inicial (ayer + hoy) y para
     * "Ver toda la programación". Respeta el nº de días configurado por fuente EPG en Opciones
     * (`EpgSourceEntity.cacheRetentionHours` ya purga en Room lo que quede fuera de esa ventana —
     * aquí solo se pide "todo lo que quede").
     *
     * A PROPÓSITO no usa [EpgResolutionCache]: esa caché indexa el histórico completo ("f") por
     * revisión de CATÁLOGO/resolución de canal, que no cambia solo porque pase el tiempo o cambie
     * el día -- un refresco EPG en segundo plano puede traer programas nuevos o purgar los viejos
     * sin tocar esa revisión, así que una caché de una apertura anterior del diálogo (aunque fuera
     * horas antes) se serviría indefinidamente. Causa real de "a medianoche solo veo el programa
     * actual, sigue igual tras el fix anterior": ese fix corregía los datos, pero seguía pidiendo
     * el histórico a través de esta caché obsoleta. Se pide una vez por apertura del diálogo -- no
     * es un camino caliente, no compensa el riesgo de servir una foto vieja.
     */
    suspend fun loadFullHistory(targetChannelId: String): List<com.trama.trama.ui.content.model.TvProgram> {
        val entry = loadedEntries.firstOrNull {
            ChannelKeyResolver.compositeKey(it.playlistId, it.item) == targetChannelId
        } ?: return emptyList()
        return withContext(Dispatchers.IO) {
            tvEpgService.resolveChannelEpg(
                playlistId = entry.playlistId,
                item = entry.item,
                fullHistory = true
            )?.programs.orEmpty()
        }
    }

    /**
     * Fuerza volver a resolver la EPG de un canal ya cargado, ignorando `epgLoaded` — a
     * diferencia de [enrichChannel], que no hace nada si ya se resolvió una vez. Necesario tras
     * cambiar el desplazamiento de tiempo EPG de "Opciones de canal": sin esto, la guía seguía
     * mostrando la programación con el desplazamiento antiguo hasta recargar toda la categoría.
     */
    fun refreshChannelEpg(targetChannelId: String) {
        if (loadedEntries.isEmpty()) return
        val index = loadedEntries.indexOfFirst { ChannelKeyResolver.compositeKey(it.playlistId, it.item) == targetChannelId }
        if (index < 0) return

        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            enrichEpgIndices(index..index, force = true)
        }
    }

    private fun startCategory(categoryId: String) {
        categoryJob?.cancel()
        enrichJob?.cancel()
        currentCategoryId = categoryId

        categoryJob = viewModelScope.launch {
            resetCategoryState()
            appendNextBatch()

            // Trama (H4): si una revisión "EPG READY" llegó mientras `loadedEntries` estaba vacío
            // (justo antes de `appendNextBatch()`, ver EpgRevisionEnrichGate), aplicarla ahora
            // sobre los canales recién cargados en vez de perderla. Sustituye al enriquecido
            // inicial normal -- ya cubre el mismo rango (`EPG_INITIAL_ENRICH_COUNT`), pero con
            // `force=true` para no confiar en un `epgLoaded` que podría venir de datos ya
            // obsoletos.
            enrichRevisionGate.consumePendingRevision()?.let { revision ->
                forceEnrichInitialChannels(revision)
                return@launch
            }

            enrichJob = viewModelScope.launch {
                val enrichCount = minOf(
                    TvGuideConstants.EPG_INITIAL_ENRICH_COUNT,
                    loadedEntries.size
                )
                if (enrichCount > 0) {
                    enrichEpgIndices(0 until enrichCount)
                }
                guideOpenedAt?.let { openedAt ->
                    EpgMetrics.log(
                        "firstPaint", EpgMetrics.elapsedMs(openedAt),
                        "phase" to "firstRender",
                        "category" to categoryId, "channels" to enrichCount
                    )
                    guideOpenedAt = null
                }
            }
        }
    }

    private fun resetCategoryState() {
        loadedEntries.clear()
        channelStates.clear()
        hasMoreFromRepo = false
        nextChannelCursor = null
    }

    private suspend fun appendNextBatch() {
        val isPaginating = loadedEntries.isNotEmpty()
        _uiState.update { it.copy(isLoadingMore = isPaginating) }

        // Trama (H1): cursor opaco en vez de `offset` -- ver TvGuideRepository.loadChannelsPage.
        // `nextChannelCursor` es `null` tanto para la primera página como para "no hay más"
        // (`hasMoreFromRepo` es lo que distingue esos dos casos, igual que antes).
        val page = withContext(Dispatchers.IO) {
            tvGuideRepository.loadChannelsPage(
                categoryId = currentCategoryId,
                cursor = nextChannelCursor,
                limit = TvGuideConstants.CHANNEL_BATCH_SIZE
            )
        }
        hasMoreFromRepo = page.hasMore
        nextChannelCursor = page.nextCursor

        if (page.entries.isEmpty()) {
            pendingActiveReveal = false
            publishChannels()
            _uiState.update { it.copy(isLoadingMore = false, hasMoreChannels = hasMoreFromRepo) }
            return
        }

        val batch = withContext(Dispatchers.Default) {
            page.entries.map { entry -> buildChannel(entry, epgLoaded = false) }
        }
        loadedEntries += page.entries
        batch.forEach { channelStates[it.id] = it }
        publishChannels()
        _uiState.update {
            it.copy(
                isLoadingMore = false,
                hasMoreChannels = hasMoreFromRepo
            )
        }
        tryRevealActive()
    }

    private suspend fun enrichEpgIndices(range: IntRange, force: Boolean = false) {
        // Snapshot de las entradas ANTES de suspender: `loadedEntries` puede vaciarse
        // (`resetCategoryState` al cambiar de categoría/playlist) mientras esta corrutina está
        // suspendida en `resolveBatch`. Se trabaja sobre la copia inmutable, nunca sobre índices
        // de la lista viva (era la causa de `IndexOutOfBoundsException` en TvViewModel.kt:339).
        val pendingEntries: List<TvGuideChannelEntry> = range.mapNotNull { index ->
            val entry = loadedEntries.getOrNull(index) ?: return@mapNotNull null
            val id = ChannelKeyResolver.compositeKey(entry.playlistId, entry.item)
            val existing = channelStates[id] ?: return@mapNotNull null
            if (!force && existing.epgLoaded) null else entry
        }
        if (pendingEntries.isEmpty()) return

        withContext(Dispatchers.IO) {
            pendingEntries.groupBy { it.playlistId }.forEach { (playlistId, entries) ->
                playlistFor(playlistId)
                val items = entries.map { it.item }
                // Un fallo al resolver un lote (p. ej. una playlist concreta) no debe abortar el
                // resto de la guía: antes, una excepción aquí tumbaba en silencio todo enrichJob
                // -sin log, sin reintento- y la guía se quedaba con canales listados pero sin
                // programación, sin que nada indicara por qué. La CancellationException SÍ se
                // propaga (si no, `runCatching` se la traga y seguimos tras un cancel).
                val epgResults = runCatching {
                    epgResolutionCache.resolveBatch(playlistId = playlistId, items = items)
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    TramaLog.w(TAG, "Fallo resolviendo EPG en lote para playlist=$playlistId (${items.size} canales)", error)
                    List(items.size) { null }
                }
                coroutineContext.ensureActive()
                entries.forEachIndexed { resultIndex, entry ->
                    val epg = epgResults.getOrNull(resultIndex)
                    val channel = buildChannel(
                        entry = entry,
                        epgLoaded = true,
                        epgIcon = epg?.iconUrl,
                        programs = epg?.programs.orEmpty()
                    )
                    channelStates[channel.id] = channel
                }
                withContext(Dispatchers.Main.immediate) {
                    publishChannels()
                }
            }
        }
    }

    private fun publishChannels() {
        val channels = loadedEntries.mapNotNull { channelStates[ChannelKeyResolver.compositeKey(it.playlistId, it.item)] }
        _uiState.update {
            it.copy(
                channels = channels,
                hasMoreChannels = hasMoreFromRepo
            )
        }
    }

    private suspend fun buildChannel(
        entry: TvGuideChannelEntry,
        epgLoaded: Boolean,
        epgIcon: String? = null,
        programs: List<com.trama.trama.ui.content.model.TvProgram> = emptyList()
    ): TvChannel {
        val playlist = playlistFor(entry.playlistId)
        val streamUrls = LiveStreamUrlResolver.resolveAlternatives(playlist, entry.item)
        val channelArchiveDays = CatchupArchiveWindow.channelArchiveDays(entry.item)
        val archiveStart = CatchupArchiveWindow.archiveStartMs(playlist, channelArchiveDays)
        val channelId = ChannelKeyResolver.compositeKey(entry.playlistId, entry.item)
        val optionsKey = ChannelOptionsKey.build(entry.playlistId, entry.item, streamUrls.firstOrNull())
        return TvChannel(
            id = channelId,
            name = entry.item.name,
            optionsKey = optionsKey,
            logoUrl = ChannelLogoResolver.resolve(
                playlistLogo = entry.item.logo,
                epgIconUrl = epgIcon,
                priority = playlist?.logoPriority ?: LogoPriority.PLAYLIST_FIRST
            ),
            programs = programs,
            streamUrl = streamUrls.firstOrNull(),
            streamUrlAlternatives = streamUrls.drop(1),
            playlistId = entry.playlistId,
            userAgent = playlist?.userAgent,
            epgLoaded = epgLoaded,
            hasCatchup = CatchupSupport.channelHasCatchup(playlist, entry.item),
            streamId = entry.item.streamId,
            catchupArchiveDays = channelArchiveDays,
            catchupArchiveStartMs = archiveStart ?: 0L
        )
    }

    private suspend fun playlistFor(playlistId: Long): PlaylistEntity? {
        return playlistCache.getOrPut(playlistId) {
            playlistRepository.getPlaylistById(playlistId)
        }
    }

    private suspend fun hasInaccessibleTvPlaylist(): Boolean {
        return playlistRepository.getEnabledPlaylists()
            .filter { it.includeTv }
            .any { playlistRepository.isPlaylistCacheInaccessible(it.id) }
    }

    companion object {
        private const val TAG = "TvViewModel"
    }
}
