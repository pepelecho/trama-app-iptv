package com.trama.trama.ui.fragments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.model.sports.SportsContentSection
import com.trama.trama.data.model.sports.SportsUiState
import com.trama.trama.data.remote.sports.SportsCountrySupport
import com.trama.trama.data.repository.SportsRepository
import com.trama.trama.ui.sports.SportsConfigNotifier
import com.trama.trama.ui.sports.SportsCountryNotifier
import com.trama.trama.ui.sports.SportsSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SportsViewModel(
    private val sportsRepository: SportsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(initialState())
    val uiState: StateFlow<SportsUiState> = _uiState.asStateFlow()
    private var liveTickJob: Job? = null
    private var progressiveLoadJob: Job? = null

    init {
        if (!SportsCountryNotifier.isSportsAvailable()) {
            applyBlockedStateImmediate()
        } else {
            load()
        }
        viewModelScope.launch {
            SportsConfigNotifier.configChanges.collect {
                reloadFromDatabase()
            }
        }
        viewModelScope.launch {
            SportsCountryNotifier.countryChanges.collect { countryCode ->
                onCountryChanged(countryCode)
            }
        }
    }

    private fun onCountryChanged(countryCode: String) {
        if (!SportsCountrySupport.isAvailable(countryCode)) {
            applyBlockedStateImmediate()
            launchSafely { sportsRepository.onCountryConfigChanged() }
            return
        }
        // otro país = otros eventos y otras horas: primero se olvida lo anterior y luego se carga
        SportsSession.invalidate()
        _uiState.value = SportsUiState(isLoading = true)
        launchSafely {
            sportsRepository.onCountryConfigChanged()
            load()
        }
    }

    /**
     * "Reintentar" tras un fallo de carga (y reentrada en la sección con el error aún en pantalla):
     * descarta la sesión en memoria y vuelve a cargar desde cero, sin dejar escapar excepciones.
     */
    fun retry() {
        if (!SportsCountryNotifier.isSportsAvailable()) {
            applyBlockedStateImmediate()
            return
        }
        SportsSession.invalidate()
        _uiState.value = SportsUiState(isLoading = true)
        load()
    }

    /**
     * Corrutina de la que NUNCA escapa una excepción: la API de deportes puede fallar, devolver
     * basura o no estar disponible, y una excepción sin capturar en `viewModelScope` cierra la app.
     */
    private fun launchSafely(block: suspend CoroutineScope.() -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            handleLoadFailure(error)
        }
    }

    /**
     * Sin nada que mostrar: estado de error limpio (la pantalla pinta "no disponible" + Reintentar).
     * Con contenido ya en pantalla: se conserva tal cual y solo se apaga el "cargando más".
     */
    private fun handleLoadFailure(error: Throwable) {
        TramaLog.w(TAG, "Fallo al cargar Deportes (API caída, respuesta inválida o error interno)", error)
        val current = _uiState.value
        if (current.countryUnavailable || !current.isEnabled) return
        _uiState.value = if (hasVisibleContent(current)) {
            current.copy(isLoadingMore = false)
        } else {
            current.copy(isLoading = false, isLoadingMore = false, errorMessage = LOAD_ERROR)
        }
    }

    fun refreshIfStale() {
        launchSafely {
            progressiveLoadJob?.join()
            // Volver a entrar en Deportes con el error anterior en pantalla: se reintenta la carga.
            if (_uiState.value.errorMessage != null && !hasVisibleContent(_uiState.value)) {
                retry()
                return@launchSafely
            }
            if (showBlockedState()) return@launchSafely
            // se ha levantado la pausa del servidor: se carga de nuevo
            if (!_uiState.value.isEnabled && !_uiState.value.countryUnavailable) {
                retry()
                return@launchSafely
            }
            if (_uiState.value.countryUnavailable &&
                sportsRepository.isSportsAvailableInCurrentCountry()
            ) {
                sportsRepository.clearUnavailableUiCacheIfNeeded()
                SportsSession.invalidate()
                _uiState.value = SportsUiState(isLoading = true)
                load()
                return@launchSafely
            }
            if (_uiState.value.countryUnavailable) return@launchSafely
            val refreshed = runCatching { sportsRepository.refreshEventsIfStale() }.getOrDefault(false)
            if (refreshed) {
                applyDbState()
            }
        }
    }

    fun reloadFromDatabase() {
        progressiveLoadJob?.cancel()
        progressiveLoadJob = launchSafely {
            applyDbState()
        }
    }

    fun startLiveUpdates() {
        if (liveTickJob?.isActive == true) return
        liveTickJob = viewModelScope.launch {
            while (true) {
                try {
                    applyLiveTick()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    TramaLog.w(TAG, "Fallo en el refresco periódico de Deportes; se reintenta en el siguiente ciclo", error)
                }
                val delayMs = runCatching {
                    sportsRepository.millisUntilNextClassificationBoundary()
                }.getOrDefault(60_000L)
                delay(delayMs)
            }
        }
    }

    fun stopLiveUpdates() {
        liveTickJob?.cancel()
        liveTickJob = null
    }

    override fun onCleared() {
        progressiveLoadJob?.cancel()
        stopLiveUpdates()
    }

    private suspend fun applyDbState() {
        if (showBlockedState()) return
        val current = _uiState.value
        if (current.isEnabled && current.loadedSections.isNotEmpty()) {
            reloadForConfigChange(current)
            return
        }
        val context = sportsRepository.prepareBuildContext() ?: return
        loadProgressively(
            context,
            startState = current.takeIf { it.loadedSections.isNotEmpty() }
        )
    }

    private suspend fun reloadForConfigChange(current: SportsUiState) {
        val context = sportsRepository.prepareBuildContext(uiPrevious = current) ?: return
        val buildBase = current.copy(loadedSections = emptySet())
        var accumulated = current

        try {
            coroutineScope {
                val mutex = Mutex()
                SportsContentSection.ALL.map { section ->
                    async {
                        val partial = sportsRepository.buildUiStateForSections(
                            context = context,
                            sections = setOf(section),
                            current = buildBase
                        )
                        mutex.withLock {
                            accumulated = mergeSectionRefresh(accumulated, partial, section)
                            publishState(
                                accumulated.copy(isLoading = false, isLoadingMore = false)
                            )
                        }
                    }
                }.awaitAll()
            }
            sportsRepository.publishUiState(accumulated)
        } catch (error: CancellationException) {
            throw error
        }
    }

    private suspend fun applyLiveTick() {
        if (_uiState.value.isLoadingMore || _uiState.value.countryUnavailable) return
        if (showBlockedState()) return
        val ticked = sportsRepository.rebuildUiStateForLiveTick() ?: return
        val merged = mergeTickState(_uiState.value, ticked)
        if (merged == _uiState.value) return
        _uiState.value = merged
        persistSession(merged)
    }

    private fun mergeTickState(current: SportsUiState, ticked: SportsUiState): SportsUiState =
        current.copy(
            cacheKey = ticked.cacheKey,
            liveEvents = if (current.hasSection(SportsContentSection.LIVE)) {
                ticked.liveEvents
            } else {
                current.liveEvents
            },
            featuredEvents = if (current.hasSection(SportsContentSection.FEATURED)) {
                ticked.featuredEvents
            } else {
                current.featuredEvents
            },
            todayEvents = if (current.hasSection(SportsContentSection.TODAY)) {
                ticked.todayEvents
            } else {
                current.todayEvents
            },
            tomorrowEvents = if (current.hasSection(SportsContentSection.TOMORROW)) {
                ticked.tomorrowEvents
            } else {
                current.tomorrowEvents
            },
            moreEvents = if (current.hasSection(SportsContentSection.MORE)) {
                ticked.moreEvents
            } else {
                current.moreEvents
            },
            // Torneos/deportes también salen de los eventos visibles: si el tick los recalcula
            // (cambio de día, eventos caducados) no deben quedarse los de ayer.
            tournamentCards = if (current.hasSection(SportsContentSection.TOURNAMENT_CARDS)) {
                ticked.tournamentCards
            } else {
                current.tournamentCards
            },
            sportCards = if (current.hasSection(SportsContentSection.SPORT_CARDS)) {
                ticked.sportCards
            } else {
                current.sportCards
            }
        )

    private fun load() {
        progressiveLoadJob?.cancel()
        progressiveLoadJob = viewModelScope.launch {
            try {
                loadInternal()
            } catch (_: CancellationException) {
                clearLoadingMore()
            } catch (error: Throwable) {
                handleLoadFailure(error)
            }
        }
    }

    private suspend fun loadInternal() {
        if (showBlockedState()) return

        sportsRepository.clearUnavailableUiCacheIfNeeded()
        if (SportsSession.get()?.countryUnavailable == true &&
            sportsRepository.isSportsAvailableInCurrentCountry()
        ) {
            SportsSession.invalidate()
        }

        val session = SportsSession.get()
        val latestConfigRevision = sportsRepository.peekConfigRevision()
        if (session != null &&
            session.isEnabled &&
            session.isFullyLoaded() &&
            SportsSession.hasVisibleContent() &&
            session.configRevision == latestConfigRevision
        ) {
            _uiState.value = sportsRepository.pruneExpiredEvents(session)
                .copy(isLoading = false, isLoadingMore = false)
            refreshInBackground()
            return
        }
        if (session != null && session.isEnabled && session.loadedSections.isNotEmpty()) {
            _uiState.value = sportsRepository.pruneExpiredEvents(session).copy(isLoading = false)
        }

        val memoryCache = sportsRepository.peekCachedUiState()
        if (memoryCache != null &&
            memoryCache.isEnabled &&
            memoryCache.isFullyLoaded() &&
            hasVisibleContent(memoryCache)
        ) {
            _uiState.value = sportsRepository.pruneExpiredEvents(memoryCache)
                .copy(isLoading = false, isLoadingMore = false)
            persistSession(memoryCache)
            refreshInBackground()
            return
        }

        val context = sportsRepository.prepareBuildContext()
        if (context != null) {
            loadProgressively(
                context,
                startState = _uiState.value.takeIf { it.loadedSections.isNotEmpty() }
            )
            refreshInBackground()
            return
        }

        if (!hasVisibleContent(_uiState.value)) {
            _uiState.value = _uiState.value.copy(isLoading = true, isLoadingMore = false, errorMessage = null)
        }

        val diskCache = sportsRepository.getCachedSportsUiState()
        if (diskCache != null &&
            diskCache.isEnabled &&
            diskCache.isFullyLoaded() &&
            !hasVisibleContent(_uiState.value)
        ) {
            _uiState.value = diskCache.copy(isLoading = false, isLoadingMore = false)
            persistSession(diskCache)
            refreshInBackground()
            return
        }

        runCatching {
            sportsRepository.loadSportsUiState(forceRefresh = diskCache == null)
        }.onSuccess { fresh ->
            if (fresh.isFullyLoaded()) {
                val normalized = fresh.copy(isLoading = false, isLoadingMore = false)
                _uiState.value = normalized
                persistSession(normalized)
            } else {
                val rebuildContext = sportsRepository.prepareBuildContext()
                if (rebuildContext != null) {
                    loadProgressively(
                        rebuildContext,
                        startState = _uiState.value.takeIf { it.loadedSections.isNotEmpty() }
                    )
                } else {
                    _uiState.value = fresh.copy(isLoading = false, isLoadingMore = false)
                    persistSession(fresh)
                }
            }
        }.onFailure { error ->
            if (!hasVisibleContent(_uiState.value)) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    errorMessage = LOAD_ERROR
                )
            } else {
                clearLoadingMore()
            }
        }

        if (hasVisibleContent(_uiState.value)) {
            refreshInBackground()
        }
    }

    private suspend fun loadProgressively(
        context: SportsRepository.SportsBuildContext,
        startState: SportsUiState? = null
    ) {
        if (showBlockedState()) return

        var accumulated = startState ?: SportsUiState(
            isLoading = false,
            isEnabled = context.isEnabled
        )

        if (accumulated.isFullyLoaded()) {
            publishState(accumulated.copy(isLoading = false, isLoadingMore = false))
            return
        }

        val base = accumulated
        val pendingSections = SportsContentSection.ALL - base.loadedSections
        publishState(base.copy(isLoading = false, isLoadingMore = true))

        try {
            coroutineScope {
                val mutex = Mutex()
                pendingSections.map { section ->
                    async {
                        val partial = sportsRepository.buildUiStateForSections(
                            context = context,
                            sections = setOf(section),
                            current = base
                        )
                        mutex.withLock {
                            accumulated = mergeSectionUpdate(accumulated, partial)
                            publishState(
                                accumulated.copy(
                                    isLoading = false,
                                    isLoadingMore = !accumulated.isFullyLoaded()
                                )
                            )
                        }
                    }
                }.awaitAll()
            }
            if (showBlockedState()) return
            publishState(accumulated.copy(isLoading = false, isLoadingMore = false))
            sportsRepository.publishUiState(accumulated)
        } catch (error: CancellationException) {
            clearLoadingMore()
            throw error
        }
    }

    private fun mergeSectionRefresh(
        current: SportsUiState,
        partial: SportsUiState,
        section: SportsContentSection
    ): SportsUiState = current.copy(
        cacheKey = partial.cacheKey,
        configRevision = partial.configRevision,
        isEnabled = partial.isEnabled,
        countryUnavailable = false,
        loadedSections = current.loadedSections + section,
        liveEvents = if (section == SportsContentSection.LIVE) partial.liveEvents else current.liveEvents,
        channelSliderItems = if (section == SportsContentSection.SLIDER) {
            partial.channelSliderItems
        } else {
            current.channelSliderItems
        },
        featuredEvents = if (section == SportsContentSection.FEATURED) {
            partial.featuredEvents
        } else {
            current.featuredEvents
        },
        todayEvents = if (section == SportsContentSection.TODAY) partial.todayEvents else current.todayEvents,
        tomorrowEvents = if (section == SportsContentSection.TOMORROW) {
            partial.tomorrowEvents
        } else {
            current.tomorrowEvents
        },
        moreEvents = if (section == SportsContentSection.MORE) partial.moreEvents else current.moreEvents,
        tournamentCards = if (section == SportsContentSection.TOURNAMENT_CARDS) {
            partial.tournamentCards
        } else {
            current.tournamentCards
        },
        sportCards = if (section == SportsContentSection.SPORT_CARDS) partial.sportCards else current.sportCards
    )

    private fun mergeSectionUpdate(
        current: SportsUiState,
        partial: SportsUiState
    ): SportsUiState {
        val newSections = partial.loadedSections - current.loadedSections
        if (newSections.isEmpty()) return current

        return current.copy(
            cacheKey = partial.cacheKey,
            configRevision = partial.configRevision,
            isEnabled = partial.isEnabled,
            countryUnavailable = false,
            loadedSections = current.loadedSections + newSections,
            liveEvents = if (SportsContentSection.LIVE in newSections) {
                partial.liveEvents
            } else {
                current.liveEvents
            },
            channelSliderItems = if (SportsContentSection.SLIDER in newSections) {
                partial.channelSliderItems
            } else {
                current.channelSliderItems
            },
            featuredEvents = if (SportsContentSection.FEATURED in newSections) {
                partial.featuredEvents
            } else {
                current.featuredEvents
            },
            todayEvents = if (SportsContentSection.TODAY in newSections) {
                partial.todayEvents
            } else {
                current.todayEvents
            },
            tomorrowEvents = if (SportsContentSection.TOMORROW in newSections) {
                partial.tomorrowEvents
            } else {
                current.tomorrowEvents
            },
            moreEvents = if (SportsContentSection.MORE in newSections) {
                partial.moreEvents
            } else {
                current.moreEvents
            },
            tournamentCards = if (SportsContentSection.TOURNAMENT_CARDS in newSections) {
                partial.tournamentCards
            } else {
                current.tournamentCards
            },
            sportCards = if (SportsContentSection.SPORT_CARDS in newSections) {
                partial.sportCards
            } else {
                current.sportCards
            }
        )
    }

    private fun applyBlockedStateImmediate() {
        progressiveLoadJob?.cancel()
        progressiveLoadJob = null
        liveTickJob?.cancel()
        liveTickJob = null
        SportsSession.invalidate()
        _uiState.value = SportsCountryNotifier.blockedUiState()
    }

    /** true si Deportes está bloqueado; la pausa del servidor no es «no disponible en tu país». */
    private suspend fun showBlockedState(): Boolean {
        val blocked = sportsRepository.blockedUiState() ?: return false
        applyBlockedStateImmediate()
        if (!blocked.countryUnavailable) _uiState.value = blocked
        return true
    }

    private fun persistSession(state: SportsUiState) {
        if (state.isEnabled && !state.countryUnavailable) {
            SportsSession.update(state)
        }
    }

    private fun publishState(state: SportsUiState) {
        _uiState.value = state
        persistSession(state)
    }

    private fun clearLoadingMore() {
        if (_uiState.value.isLoadingMore) {
            _uiState.value = _uiState.value.copy(isLoadingMore = false)
        }
    }

    private fun refreshInBackground() {
        launchSafely {
            progressiveLoadJob?.join()
            if (showBlockedState()) return@launchSafely
            val refreshed = runCatching { sportsRepository.refreshEventsIfStale() }.getOrDefault(false)
            if (refreshed) {
                applyDbState()
            }
        }
    }

    private fun initialState(): SportsUiState {
        if (!SportsCountryNotifier.isSportsAvailable()) {
            return SportsCountryNotifier.blockedUiState()
        }
        return SportsSession.get()
            ?.takeUnless { it.countryUnavailable || !it.isEnabled }
            ?.copy(isLoading = false, isLoadingMore = false)
            ?: SportsUiState(isLoading = true)
    }

    private fun hasVisibleContent(state: SportsUiState): Boolean =
        state.loadedSections.isNotEmpty() ||
            state.liveEvents.isNotEmpty() ||
            state.featuredEvents.isNotEmpty() ||
            state.todayEvents.isNotEmpty() ||
            state.tomorrowEvents.isNotEmpty() ||
            state.moreEvents.isNotEmpty() ||
            state.channelSliderItems.isNotEmpty()

    private companion object {
        const val TAG = "SportsViewModel"

        /** Marca interna de "la carga falló": cada pantalla muestra su propio texto localizado. */
        const val LOAD_ERROR = "load_error"
    }
}
