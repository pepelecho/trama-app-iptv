package com.trama.trama.data.repository

import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.dao.SportsConfigDao
import com.trama.trama.data.local.dao.SportsEventDao
import com.trama.trama.data.local.dao.SportsLeagueDao
import com.trama.trama.data.local.dao.SportsTeamDao
import com.trama.trama.data.local.entities.SportsCacheMetaEntity
import com.trama.trama.data.local.entities.SportsEventEntity
import com.trama.trama.data.local.entities.SportsFilterSportEntity
import com.trama.trama.data.local.entities.SportsFeaturedRuleEntity
import com.trama.trama.data.local.entities.SportsJsonLists
import com.trama.trama.data.local.entities.SportsLeagueEntity
import com.trama.trama.data.local.entities.SportsSportPriorityEntity
import com.trama.trama.data.local.entities.SportsTeamEntity
import com.trama.trama.data.model.sports.SportsCatalogItem
import com.trama.trama.data.model.sports.SportsContentSection
import com.trama.trama.data.model.sports.SportsEventRecord
import com.trama.trama.data.model.sports.SportsFeaturedRule
import com.trama.trama.data.model.sports.SportsLeagueRecord
import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.data.model.sports.SportsTeamRecord
import com.trama.trama.data.model.sports.SportsUiState
import com.trama.trama.data.remote.sports.PlayArenaParser
import com.trama.trama.data.remote.sports.SportsApiClient
import com.trama.trama.data.remote.sports.SportsApiUrls
import com.trama.trama.data.remote.sports.SportsCountrySupport
import com.trama.trama.data.sports.SportsCatalogProvider
import com.trama.trama.data.sports.SportsChannelProvider
import com.trama.trama.data.sports.SportsConfigUpgrade
import com.trama.trama.data.sports.SportsEventClassifier
import com.trama.trama.data.sports.SportsEventMapper
import com.trama.trama.data.sports.SportsEventSorter
import com.trama.trama.data.sports.SportsEventVisibility
import com.trama.trama.data.sports.SportsTextUtils
import com.trama.trama.data.sports.SportsFeaturedMatcher
import com.trama.trama.data.sports.SportsNames
import com.trama.trama.data.search.SearchConstants
import com.trama.trama.data.search.SearchTextMatcher
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.sports.SportsConfigNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.TimeZone
import java.util.UUID

class SportsRepository(
    private val eventDao: SportsEventDao,
    private val teamDao: SportsTeamDao,
    private val leagueDao: SportsLeagueDao,
    private val configDao: SportsConfigDao,
    private val sportsChannelsRepository: SportsChannelsRepository,
    private val configRepository: ConfigRepository,
    private val apiClient: SportsApiClient = SportsApiClient()
) {
    // Ahora hay varios disparadores independientes (apertura de la app,
    // ProcessLifecycleOwner, la alarma horaria y el WorkManager de respaldo)
    // que pueden llamar a refreshEventsIfNeeded() casi a la vez. Sin este
    // mutex, dos llamadas concurrentes verían la misma caché "caducada" y
    // lanzarían cada una su propia petición de red redundante.
    private val eventsRefreshMutex = Mutex()

    @Volatile
    private var memoryCachedUiState: SportsUiState? = null

    @Volatile
    private var activeCountryCode: String? = null

    @Volatile
    private var configRevision: Long = 0L

    @Volatile
    private var channelsFetchedAt: Long = 0L

    @Volatile
    private var namesLanguage: String = ""

    @Volatile
    private var sportsCatalogFetchedAt: Long = 0L

    @Volatile
    private var teamsAutocompleteEnabled: Boolean = true

    @Volatile
    private var memoryEventRecords: List<SportsEventRecord>? = null

    @Volatile
    private var searchableEvents: List<SearchableSportsEvent>? = null

    private data class SearchableSportsEvent(
        val record: SportsEventRecord,
        val searchText: String
    )

    @Volatile
    private var cachedFeaturedRules: List<SportsFeaturedRule>? = null

    @Volatile
    private var cachedSportPriorityMap: Map<String, Int>? = null

    data class SportsBuildContext(
        val records: List<SportsEventRecord>,
        val recordsHash: Long,
        val featuredRules: List<SportsFeaturedRule>,
        val classified: SportsEventClassifier.ClassifiedEvents,
        val featuredRecords: List<SportsEventRecord>,
        val priorities: Map<String, Int>,
        val isEnabled: Boolean,
        val previous: SportsUiState?
    )

    fun isTeamsAutocompleteEnabled(): Boolean = teamsAutocompleteEnabled

    fun isSportsCatalogAutocompleteEnabled(): Boolean = SportsCatalogProvider.isAutocompleteEnabled()

    fun getSportCatalogNames(): List<String> = SportsCatalogProvider.sportNames()

    fun getSportCatalogItems(): List<SportsCatalogItem> = SportsCatalogProvider.allItems()

    fun peekCachedUiState(): SportsUiState? = peekEnabledCachedUiState()

    fun peekConfigRevision(): Long = configRevision

    suspend fun isSportsAvailableInCurrentCountry(): Boolean = withContext(Dispatchers.IO) {
        SportsCountrySupport.isAvailable(currentCountryCode())
    }

    suspend fun blockedUiState(): SportsUiState? = withContext(Dispatchers.IO) {
        disabledStateAfterRetry()
    }

    suspend fun clearUnavailableUiCacheIfNeeded() = withContext(Dispatchers.IO) {
        val cached = memoryCachedUiState ?: return@withContext
        if ((cached.countryUnavailable || !cached.isEnabled) &&
            SportsCountrySupport.isAvailable(currentCountryCode())
        ) {
            memoryCachedUiState = null
        }
    }

    suspend fun onCountryConfigChanged() = withContext(Dispatchers.IO) {
        if (!SportsCountrySupport.isAvailable(currentCountryCode())) {
            memoryCachedUiState = null
        } else {
            invalidateCountryCache()
        }
        activeCountryCode = currentCountryCode()
        notifyFeaturedRemindersSync()
    }

    suspend fun rebuildUiStateFromDb(): SportsUiState? = withContext(Dispatchers.IO) {
        buildDisabledUiStateIfNeeded()?.let { return@withContext it }
        buildUiStateFromDb()?.also { memoryCachedUiState = it }
    }

    suspend fun rebuildUiStateForLiveTick(): SportsUiState? = withContext(Dispatchers.IO) {
        buildDisabledUiStateIfNeeded()?.let { return@withContext null }
        val previous = peekEnabledCachedUiState() ?: return@withContext rebuildUiStateFromDb()
        val records = visibleEventRecords()
        if (records.isEmpty()) {
            // Todo lo que queda en BD ya ha caducado (p. ej. la API lleva un día sin responder):
            // antes se devolvía null y la pantalla se quedaba para siempre con los eventos de
            // ayer del estado cacheado. Se vacían las listas en vez de conservar lo caducado.
            return@withContext previous.copy(
                liveEvents = emptyList(),
                featuredEvents = emptyList(),
                todayEvents = emptyList(),
                tomorrowEvents = emptyList(),
                moreEvents = emptyList(),
                tournamentCards = emptyList(),
                sportCards = emptyList()
            ).also { memoryCachedUiState = it }
        }

        val recordsHash = computeEventsContentHash(records)
        if (previous.cacheKey != recordsHash || previous.configRevision != configRevision) {
            return@withContext buildUiStateFromDb()?.also { memoryCachedUiState = it }
        }

        val featuredRules = featuredRulesCached()
        val priorities = sportPriorityMapCached()
        SportsEventSorter.updatePriorities(priorities)
        val classified = SportsEventClassifier.classify(records, priorities)
        val featuredRecords = SportsFeaturedMatcher.featuredEvents(records, featuredRules)
        val current = java.util.Date()

        buildUiStateFromDb(previous, records, recordsHash, featuredRules, classified, featuredRecords, current)
            .copy(loadedSections = previous.loadedSections)
            .also { memoryCachedUiState = it }
    }

    /**
     * Los [SportsUiState] cacheados (sesión y memoria, que viven lo que viva el proceso: días en
     * Android TV) guardan eventos YA mapeados, así que no pasan por [visibleEventRecords] al
     * volver a mostrarse: sin esto, al reabrir Deportes al día siguiente se veían los eventos de
     * ayer hasta que un refresco reconstruía el estado. Se conservan solo los eventos que siguen
     * siendo visibles según la BD actual.
     */
    suspend fun pruneExpiredEvents(state: SportsUiState): SportsUiState = withContext(Dispatchers.IO) {
        val visibleIds = visibleEventRecords().mapTo(HashSet()) { it.id }
        fun List<SportsEvent>.onlyVisible(): List<SportsEvent> =
            filter { event -> event.eventId == null || event.eventId in visibleIds }
        state.copy(
            liveEvents = state.liveEvents.onlyVisible(),
            featuredEvents = state.featuredEvents.onlyVisible(),
            todayEvents = state.todayEvents.onlyVisible(),
            tomorrowEvents = state.tomorrowEvents.onlyVisible(),
            moreEvents = state.moreEvents.onlyVisible()
        )
    }

    suspend fun prepareBuildContext(uiPrevious: SportsUiState? = null): SportsBuildContext? =
        withContext(Dispatchers.IO) {
        if (buildDisabledUiStateIfNeeded() != null) return@withContext null
        refreshChannelsIfNeeded(forceRefresh = false)
        val records = visibleEventRecords()
        if (records.isEmpty()) return@withContext null

        val meta = configDao.getCacheMeta()
        val recordsHash = computeEventsContentHash(records)
        val featuredRules = featuredRulesCached()
        val priorities = sportPriorityMapCached()
        SportsEventSorter.updatePriorities(priorities)
        val classified = SportsEventClassifier.classify(records, priorities)
        val featuredRecords = SportsFeaturedMatcher.featuredEvents(records, featuredRules)

        SportsBuildContext(
            records = records,
            recordsHash = recordsHash,
            featuredRules = featuredRules,
            classified = classified,
            featuredRecords = featuredRecords,
            priorities = priorities,
            isEnabled = meta?.eventsEnabled ?: true,
            previous = uiPrevious ?: memoryCachedUiState
        )
    }

    suspend fun buildUiStateForSections(
        context: SportsBuildContext,
        sections: Set<SportsContentSection>,
        current: SportsUiState
    ): SportsUiState = withContext(Dispatchers.IO) {
        val currentDate = java.util.Date()
        val previous = context.previous
        val eventsUnchanged = previous != null && previous.cacheKey == context.recordsHash
        val reuseStaticSections = eventsUnchanged &&
            previous.configRevision == configRevision

        var state = current.copy(
            isLoading = false,
            isEnabled = context.isEnabled,
            countryUnavailable = false,
            cacheKey = context.recordsHash,
            configRevision = configRevision,
            loadedSections = current.loadedSections + sections
        )

        if (SportsContentSection.LIVE in sections) {
            state = state.copy(
                liveEvents = SportsEventMapper.mapEvents(
                    context.classified.nowEvents,
                    context.featuredRules,
                    currentDate
                )
            )
        }
        if (SportsContentSection.SLIDER in sections) {
            val shouldReuseSlider = eventsUnchanged && previous.configRevision == configRevision
            val sliderItems = if (shouldReuseSlider) {
                previous.channelSliderItems
            } else {
                sportsChannelsRepository.loadSliderItems()
            }
            state = state.copy(channelSliderItems = sliderItems)
        }
        if (SportsContentSection.FEATURED in sections) {
            state = state.copy(
                featuredEvents = SportsEventMapper.mapEvents(
                    context.featuredRecords,
                    context.featuredRules,
                    currentDate
                )
            )
        }
        if (SportsContentSection.TODAY in sections) {
            state = state.copy(
                todayEvents = SportsEventMapper.mapEvents(
                    context.classified.upcomingEvents,
                    context.featuredRules,
                    currentDate
                )
            )
        }
        if (SportsContentSection.TOMORROW in sections) {
            state = state.copy(
                tomorrowEvents = SportsEventMapper.mapEvents(
                    context.classified.tomorrowEvents,
                    context.featuredRules,
                    currentDate
                )
            )
        }
        if (SportsContentSection.MORE in sections) {
            state = state.copy(
                moreEvents = SportsEventMapper.mapEvents(
                    context.classified.moreEvents,
                    context.featuredRules,
                    currentDate
                )
            )
        }
        if (SportsContentSection.TOURNAMENT_CARDS in sections) {
            val cards = if (reuseStaticSections) {
                previous.tournamentCards
            } else {
                SportsEventMapper.buildTournamentCards(context.records, context.priorities)
            }
            state = state.copy(tournamentCards = cards)
        }
        if (SportsContentSection.SPORT_CARDS in sections) {
            val cards = if (reuseStaticSections) {
                previous.sportCards
            } else {
                SportsEventMapper.buildSportCards(context.records, context.priorities)
            }
            state = state.copy(sportCards = cards)
        }

        if (state.isFullyLoaded()) {
            memoryCachedUiState = state
        }
        state
    }

    fun publishUiState(state: SportsUiState) {
        if (state.isEnabled && !state.countryUnavailable) {
            memoryCachedUiState = state
        }
    }

    suspend fun getCachedSportsUiState(): SportsUiState? = withContext(Dispatchers.IO) {
        peekEnabledCachedUiState() ?: rebuildUiStateFromDb()?.takeIf { it.isEnabled && !it.countryUnavailable }
    }

    suspend fun loadSportsUiState(forceRefresh: Boolean = false): SportsUiState = withContext(Dispatchers.IO) {
        ensureDefaultConfig()

        disabledStateAfterRetry()?.let { unavailable ->
            memoryCachedUiState = null
            return@withContext unavailable
        }

        val cachedUi = if (!forceRefresh) buildUiStateFromDb() else null
        if (cachedUi != null && !isEventsCacheStale()) {
            refreshChannelsIfNeeded(forceRefresh = false)
            val state = buildDisabledUiStateIfNeeded()
                ?: buildUiStateFromDb()
                ?: cachedUi
            if (state.isEnabled && !state.countryUnavailable) {
                memoryCachedUiState = state
            }
            return@withContext state
        }

        if (cachedUi != null && !forceRefresh) {
            refreshEventsIfNeeded(forceRefresh = false)
            refreshChannelsIfNeeded(forceRefresh = false)
            val state = buildDisabledUiStateIfNeeded()
                ?: buildUiStateFromDb()
                ?: cachedUi
            if (state.isEnabled && !state.countryUnavailable) {
                memoryCachedUiState = state
            }
            return@withContext state
        }

        refreshEventsIfNeeded(forceRefresh)
        refreshChannelsIfNeeded(forceRefresh = false)
        val state = buildDisabledUiStateIfNeeded()
            ?: buildUiStateFromDb()
            ?: SportsUiState(
                isLoading = false,
                isEnabled = true,
                errorMessage = if (eventRecords().isEmpty()) "Deportes no disponibles" else null
            )
        if (state.isEnabled && !state.countryUnavailable) {
            memoryCachedUiState = state
        }
        state
    }

    suspend fun refreshEventsIfStale(): Boolean = withContext(Dispatchers.IO) {
        // con la API en pausa se sigue preguntando: la pausa se levanta sola
        if (buildDisabledUiStateIfNeeded()?.countryUnavailable == true) {
            memoryCachedUiState = null
            return@withContext false
        }
        if (!isEventsCacheStale()) return@withContext false
        refreshEventsIfNeeded(forceRefresh = false)
        refreshChannelsIfNeeded(forceRefresh = false)
        val state = buildUiStateFromDb()
        if (state != null) {
            memoryCachedUiState = state
        }
        state != null
    }

    suspend fun refreshChannelsIfNeeded(forceRefresh: Boolean = false) = withContext(Dispatchers.IO) {
        if (buildDisabledUiStateIfNeeded()?.countryUnavailable == true) return@withContext
        val endpoints = resolveEndpoints() ?: return@withContext
        val language = currentLanguage()
        val stale = channelsFetchedAt == 0L || namesLanguage != language ||
            System.currentTimeMillis() - channelsFetchedAt > CHANNELS_CACHE_TTL_MS
        if (!forceRefresh && !stale) return@withContext

        runCatching {
            SportsChannelProvider.update(
                PlayArenaParser.channelLogos(apiClient.fetch(endpoints.channels), endpoints.images)
            )
            if (language == "es") {
                SportsNames.clear()
            } else {
                SportsNames.update(
                    sports = PlayArenaParser.localizedNames(apiClient.fetch(endpoints.sports), "sports", language),
                    leagues = PlayArenaParser.localizedNames(apiClient.fetch(endpoints.competitions), "competitions", language)
                )
            }
            namesLanguage = language
            channelsFetchedAt = System.currentTimeMillis()
        }.onFailure { error ->
            TramaLog.w(TAG, "Error al cargar canales deportivos", error)
        }
    }

    suspend fun refreshSportsCatalogIfNeeded(forceRefresh: Boolean = false) = withContext(Dispatchers.IO) {
        if (buildDisabledUiStateIfNeeded()?.countryUnavailable == true) return@withContext
        val endpoints = resolveEndpoints() ?: return@withContext
        val stale = sportsCatalogFetchedAt == 0L ||
            System.currentTimeMillis() - sportsCatalogFetchedAt > SPORTS_CATALOG_CACHE_TTL_MS
        if (!forceRefresh && !stale) return@withContext

        runCatching {
            SportsCatalogProvider.update(PlayArenaParser.sports(apiClient.fetch(endpoints.sports)), true)
            sportsCatalogFetchedAt = System.currentTimeMillis()
        }.onFailure { error ->
            TramaLog.w(TAG, "Error al cargar catálogo de deportes", error)
        }
    }

    suspend fun millisUntilNextClassificationBoundary(): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val boundaries = visibleEventRecords()
            .flatMap { record ->
                listOf(
                    SportsEventSorter.parseDate(record.fechaInicio).time,
                    SportsEventSorter.parseDate(record.fechaFin).time
                )
            }
            .filter { it > now }
        val nextBoundary = boundaries.minOrNull()
        when {
            nextBoundary == null -> LIVE_TICK_MAX_MS
            else -> (nextBoundary - now).coerceIn(LIVE_TICK_MIN_MS, LIVE_TICK_MAX_MS)
        }
    }

    suspend fun getTeamsLocal(): List<SportsTeamRecord> = withContext(Dispatchers.IO) {
        teamDao.getAll().map { it.toRecord() }
    }

    suspend fun getLeaguesLocal(): List<SportsLeagueRecord> = withContext(Dispatchers.IO) {
        leagueDao.getAll().map { it.toRecord() }
    }

    suspend fun searchEvents(
        normalizedQuery: String,
        limit: Int = SearchConstants.SPORTS_LIMIT
    ): List<SportsEvent> = withContext(Dispatchers.IO) {
        if (normalizedQuery.length < SearchTextMatcher.MIN_QUERY_LENGTH || limit <= 0) {
            return@withContext emptyList()
        }
        if (buildDisabledUiStateIfNeeded() != null) return@withContext emptyList()

        val featuredRules = featuredRulesCached()
        val current = java.util.Date()
        searchableEventRecords()
            .asSequence()
            .filter { it.searchText.contains(normalizedQuery) }
            .take(limit)
            .map { entry ->
                SportsEventMapper.toSportsEvent(
                    record = entry.record,
                    isFavorite = SportsFeaturedMatcher.isFeatured(entry.record, featuredRules),
                    current = current
                )
            }
            .toList()
    }

    suspend fun loadFilteredEvents(
        filter: SportsListFilter,
        filterValue: String? = null
    ): List<SportsEvent> = withContext(Dispatchers.IO) {
        val records = visibleEventRecords()
        val priorities = loadSportPriorityMap()
        SportsEventSorter.updatePriorities(priorities)
        val featuredRules = loadFeaturedRules()
        val classified = SportsEventClassifier.classify(records, priorities)
        val current = java.util.Date()

        val selectedRecords = when (filter) {
            SportsListFilter.LIVE -> classified.nowEvents
            SportsListFilter.FEATURED -> SportsFeaturedMatcher.featuredEvents(records, featuredRules)
            SportsListFilter.TODAY -> classified.upcomingEvents
            SportsListFilter.FROM_TODAY -> records
            SportsListFilter.TOMORROW -> classified.tomorrowEvents
            SportsListFilter.MORE -> classified.moreEvents
            SportsListFilter.SPORT -> records.filter { it.deporte == filterValue }
            SportsListFilter.TOURNAMENT -> records.filter { it.liga == filterValue }
        }
        SportsEventMapper.mapEvents(
            if (filter == SportsListFilter.FEATURED) {
                selectedRecords
            } else {
                SportsEventSorter.sortBySportPriority(selectedRecords, priorities)
            },
            featuredRules,
            current
        )
    }

    suspend fun refreshTeamsAndLeagues(forceRefresh: Boolean = false) = withContext(Dispatchers.IO) {
        if (buildDisabledUiStateIfNeeded()?.countryUnavailable == true) return@withContext
        val endpoints = resolveEndpoints() ?: return@withContext
        val meta = configDao.getCacheMeta()
        val stale = meta == null || System.currentTimeMillis() - meta.teamsFetchedAt > TEAMS_CACHE_TTL_MS
        if (!forceRefresh && !stale) {
            teamsAutocompleteEnabled = meta.teamsEnabled
            if (teamDao.getAll().isNotEmpty()) return@withContext
        }

        runCatching {
            val sports = PlayArenaParser.sportNamesById(apiClient.fetch(endpoints.sports))
            val language = currentLanguage()
            val teams = PlayArenaParser.teams(apiClient.fetch(endpoints.teams), sports, endpoints.images, language)
            val leagues = PlayArenaParser.competitions(apiClient.fetch(endpoints.competitions), sports, endpoints.images, language)
            val fetchedAt = System.currentTimeMillis()
            teamsAutocompleteEnabled = true
            configDao.upsertCacheMeta(
                (configDao.getCacheMeta() ?: SportsCacheMetaEntity()).copy(
                    teamsFetchedAt = fetchedAt,
                    teamsEnabled = true
                )
            )
            teamDao.deleteAll()
            leagueDao.deleteAll()
            teamDao.insertAll(teams.map { it.toEntity(fetchedAt) })
            leagueDao.insertAll(leagues.map { it.toEntity(fetchedAt) })
        }.onFailure { error ->
            TramaLog.w(TAG, "Error al refrescar equipos/ligas deportivas", error)
        }
    }

    suspend fun getTeams(): List<SportsTeamRecord> = withContext(Dispatchers.IO) {
        if (teamDao.getAll().isEmpty() || isTeamsCacheStale()) {
            refreshTeamsAndLeagues(forceRefresh = teamDao.getAll().isEmpty())
        }
        teamDao.getAll().map { it.toRecord() }
    }

    suspend fun getLeagues(): List<SportsLeagueRecord> = withContext(Dispatchers.IO) {
        if (leagueDao.getAll().isEmpty() || isTeamsCacheStale()) {
            refreshTeamsAndLeagues(forceRefresh = leagueDao.getAll().isEmpty())
        }
        leagueDao.getAll().map { it.toRecord() }
    }

    suspend fun getSportPriorityNames(): List<String> = withContext(Dispatchers.IO) {
        ensureDefaultConfig()
        configDao.getSportPriorities().sortedBy { it.sortOrder }.map { it.sportName }
    }

    suspend fun saveSportPriorities(sports: List<String>) = withContext(Dispatchers.IO) {
        configDao.replaceSportPriorities(
            sports.mapIndexed { index, sport ->
                SportsSportPriorityEntity(sportName = sport, sortOrder = index + 1)
            }
        )
        bumpConfigRevision()
        SportsEventSorter.updatePriorities(loadSportPriorityMap())
    }

    suspend fun getFilterSportNames(): List<String> = withContext(Dispatchers.IO) {
        configDao.getFilterSports().sortedBy { it.sortOrder }.map { it.sportName }
    }

    suspend fun saveFilterSports(sports: List<String>) = withContext(Dispatchers.IO) {
        configDao.replaceFilterSports(
            sports.mapIndexed { index, sport ->
                SportsFilterSportEntity(sportName = sport, sortOrder = index + 1)
            }
        )
    }

    suspend fun getFeaturedRules(): List<SportsFeaturedRule> = withContext(Dispatchers.IO) {
        ensureDefaultConfig()
        loadFeaturedRules()
    }

    suspend fun saveFeaturedRules(rules: List<SportsFeaturedRule>) = withContext(Dispatchers.IO) {
        configDao.replaceFeaturedRules(
            rules.mapIndexed { index, rule ->
                SportsFeaturedRuleEntity.fromRule(rule.copy(sortOrder = index + 1))
            }
        )
        bumpConfigRevision()
        notifyFeaturedRemindersSync()
    }

    suspend fun isFeaturedAutoRemindersEnabled(): Boolean = withContext(Dispatchers.IO) {
        configDao.getCacheMeta()?.featuredAutoRemindersEnabled ?: true
    }

    suspend fun setFeaturedAutoRemindersEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        val meta = configDao.getCacheMeta() ?: SportsCacheMetaEntity()
        configDao.upsertCacheMeta(meta.copy(featuredAutoRemindersEnabled = enabled))
        notifyFeaturedRemindersSync()
    }

    suspend fun onSportsChannelsSelectionChanged() = withContext(Dispatchers.IO) {
        bumpConfigRevision()
        sportsChannelsRepository.invalidateSliderCache()
        sportsChannelsRepository.invalidateCategoryCache()
    }

    @Volatile
    private var featuredRemindersSyncListener: (suspend () -> Unit)? = null

    fun setFeaturedRemindersSyncListener(listener: (suspend () -> Unit)?) {
        featuredRemindersSyncListener = listener
    }

    private suspend fun notifyFeaturedRemindersSync() {
        featuredRemindersSyncListener?.invoke()
    }

    private suspend fun onEventsRefreshed() {
        notifyFeaturedRemindersSync()
    }

    private fun bumpConfigRevision() {
        configRevision += 1
        cachedFeaturedRules = null
        cachedSportPriorityMap = null
    }

    private suspend fun refreshEventsIfNeeded(forceRefresh: Boolean): Boolean = eventsRefreshMutex.withLock {
        if (buildDisabledUiStateIfNeeded()?.countryUnavailable == true) return@withLock false
        val endpoints = resolveEndpoints() ?: return@withLock false
        val meta = configDao.getCacheMeta()
        val stale = meta == null || System.currentTimeMillis() - meta.eventsFetchedAt > EVENTS_CACHE_TTL_MS
        if (!forceRefresh && !stale && eventRecords().isNotEmpty()) {
            return@withLock true
        }

        runCatching {
            val index = PlayArenaParser.index(apiClient.fetch(endpoints.index))
            val fetchedAt = System.currentTimeMillis()
            if (!index.isEnabled(endpoints.country)) {
                saveEventsMeta(fetchedAt, enabled = false, hash = "pausa|${endpoints.country}")
                eventDao.replaceAll(emptyList())
                invalidateEventRecords()
                return@withLock false
            }
            // la zona va en la huella: las horas se guardan ya convertidas
            val zone = TimeZone.getDefault()
            val language = currentLanguage()
            // el país va el último: forgetOtherCountryEvents lo lee de ahí
            val published = index.hashes["countries/${endpoints.country}.json"].orEmpty()
            fun eventsHash(file: String) = listOf(file, zone.id, language, endpoints.country).joinToString("|")
            val hash = eventsHash(published)
            // con otro idioma los equipos guardados también hay que volver a bajarlos
            val previousLanguage = meta?.eventsHash?.split('|')?.let { it.getOrNull(it.size - 2) }
            if (previousLanguage != null && previousLanguage != language) {
                configDao.getCacheMeta()?.let { configDao.upsertCacheMeta(it.copy(teamsFetchedAt = 0L)) }
            }
            if (hash == meta?.eventsHash && eventRecords().isNotEmpty()) {
                saveEventsMeta(fetchedAt, enabled = true, hash = hash)
            } else {
                val download = apiClient.fetchHashed(endpoints.events)
                val events = PlayArenaParser.events(download.json, endpoints.country, zone, language)
                eventDao.replaceAll(events.map { SportsEventEntity.fromRecord(it, fetchedAt) })
                // La huella de lo que ha llegado: si la caché de GitHub entrega un archivo anterior
                // al del índice, no coincidirá y se volverá a bajar en el siguiente refresco.
                saveEventsMeta(fetchedAt, enabled = true, hash = eventsHash(if (published.isEmpty()) "" else download.sha256))
                invalidateEventRecords()
            }
            onEventsRefreshed()
            true
        }.getOrElse { error ->
            TramaLog.w(TAG, "Error al refrescar eventos deportivos", error)
            eventRecords().isNotEmpty()
        }
    }

    /** Se relee la fila: mientras se descargaba, el usuario puede haber cambiado sus ajustes. */
    private suspend fun saveEventsMeta(fetchedAt: Long, enabled: Boolean, hash: String) {
        configDao.upsertCacheMeta(
            (configDao.getCacheMeta() ?: SportsCacheMetaEntity()).copy(
                eventsFetchedAt = fetchedAt,
                eventsEnabled = enabled,
                eventsHash = hash
            )
        )
    }

    private suspend fun buildUiStateFromDb(): SportsUiState? {
        if (buildDisabledUiStateIfNeeded() != null) return null
        val records = visibleEventRecords()
        if (records.isEmpty()) return null

        val meta = configDao.getCacheMeta()
        val recordsHash = computeEventsContentHash(records)
        val previous = memoryCachedUiState
        val featuredRules = featuredRulesCached()
        val priorities = sportPriorityMapCached()
        SportsEventSorter.updatePriorities(priorities)
        val classified = SportsEventClassifier.classify(records, priorities)
        val featuredRecords = SportsFeaturedMatcher.featuredEvents(records, featuredRules)
        val current = java.util.Date()

        return buildUiStateFromDb(
            previous = previous,
            records = records,
            recordsHash = recordsHash,
            featuredRules = featuredRules,
            classified = classified,
            featuredRecords = featuredRecords,
            current = current,
            isEnabled = meta?.eventsEnabled ?: true
        )
    }

    private suspend fun buildUiStateFromDb(
        previous: SportsUiState?,
        records: List<SportsEventRecord>,
        recordsHash: Long,
        featuredRules: List<SportsFeaturedRule>,
        classified: SportsEventClassifier.ClassifiedEvents,
        featuredRecords: List<SportsEventRecord>,
        current: java.util.Date,
        isEnabled: Boolean = true
    ): SportsUiState {
        val reuseStaticSections = previous != null &&
            previous.cacheKey == recordsHash &&
            previous.configRevision == configRevision
        val eventsUnchanged = previous != null && previous.cacheKey == recordsHash

        val priorities = sportPriorityMapCached()
        SportsEventSorter.updatePriorities(priorities)

        return SportsUiState(
            isLoading = false,
            isEnabled = isEnabled,
            cacheKey = recordsHash,
            configRevision = configRevision,
            channelSliderItems = if (eventsUnchanged && previous.configRevision == configRevision) {
                previous.channelSliderItems
            } else {
                sportsChannelsRepository.loadSliderItems()
            },
            liveEvents = SportsEventMapper.mapEvents(classified.nowEvents, featuredRules, current),
            featuredEvents = SportsEventMapper.mapEvents(featuredRecords, featuredRules, current),
            todayEvents = SportsEventMapper.mapEvents(classified.upcomingEvents, featuredRules, current),
            tomorrowEvents = SportsEventMapper.mapEvents(classified.tomorrowEvents, featuredRules, current),
            moreEvents = SportsEventMapper.mapEvents(classified.moreEvents, featuredRules, current),
            tournamentCards = if (reuseStaticSections) {
                previous.tournamentCards
            } else {
                SportsEventMapper.buildTournamentCards(records, priorities)
            },
            sportCards = if (reuseStaticSections) {
                previous.sportCards
            } else {
                SportsEventMapper.buildSportCards(records, priorities)
            },
            loadedSections = SportsContentSection.ALL
        )
    }

    private suspend fun featuredRulesCached(): List<SportsFeaturedRule> =
        cachedFeaturedRules ?: loadFeaturedRules().also { cachedFeaturedRules = it }

    private suspend fun sportPriorityMapCached(): Map<String, Int> =
        cachedSportPriorityMap ?: loadSportPriorityMap().also { cachedSportPriorityMap = it }

    private suspend fun eventRecords(): List<SportsEventRecord> {
        memoryEventRecords?.let { return it }
        return eventDao.getAll()
            .map { it.toRecord() }
            .also {
                memoryEventRecords = it
                searchableEvents = null
            }
    }

    private suspend fun visibleEventRecords(): List<SportsEventRecord> =
        SportsEventVisibility.filterForUi(eventRecords())

    private suspend fun searchableEventRecords(): List<SearchableSportsEvent> {
        val records = visibleEventRecords()
        searchableEvents?.takeIf { it.size == records.size }?.let { return it }
        return records.map { record ->
            SearchableSportsEvent(
                record = record,
                searchText = buildEventSearchText(record)
            )
        }.also { searchableEvents = it }
    }

    private fun buildEventSearchText(record: SportsEventRecord): String = buildString {
        append(SportsTextUtils.normalizar(record.evento))
        append(' ')
        // también por como se ve en el idioma de la app
        append(SportsTextUtils.normalizar(record.eventoLocal))
        append(' ')
        append(SportsTextUtils.normalizar(SportsNames.sport(record.deporte)))
        append(' ')
        append(SportsTextUtils.normalizar(SportsNames.league(record.liga)))
        append(' ')
        append(SportsTextUtils.normalizar(record.deporte))
        append(' ')
        append(SportsTextUtils.normalizar(record.liga))
        append(' ')
        append(SportsTextUtils.normalizar(record.canal))
    }

    private fun invalidateEventRecords() {
        memoryEventRecords = null
        searchableEvents = null
    }

    /** La pausa del servidor se levanta sola: con la caché caducada se vuelve a preguntar. */
    private suspend fun disabledStateAfterRetry(): SportsUiState? {
        forgetOtherCountryEvents()
        val blocked = buildDisabledUiStateIfNeeded() ?: return null
        val checkedAt = configDao.getCacheMeta()?.eventsFetchedAt ?: 0L
        if (blocked.countryUnavailable || System.currentTimeMillis() - checkedAt <= EVENTS_CACHE_TTL_MS) {
            return blocked
        }
        refreshEventsIfNeeded(forceRefresh = false)
        return buildDisabledUiStateIfNeeded()
    }

    /** Al cambiar de país, lo guardado del anterior no vale: se borra y se vuelve a descargar. */
    private suspend fun forgetOtherCountryEvents() {
        val country = SportsCountrySupport.apiRegionKey(currentCountryCode()) ?: return
        val meta = configDao.getCacheMeta() ?: return
        if (meta.eventsHash.isBlank() || meta.eventsHash.substringAfterLast('|') == country) return
        eventDao.replaceAll(emptyList())
        saveEventsMeta(fetchedAt = 0L, enabled = true, hash = "")
        invalidateEventRecords()
        memoryCachedUiState = null
    }

    private suspend fun buildDisabledUiStateIfNeeded(): SportsUiState? {
        if (!SportsCountrySupport.isAvailable(currentCountryCode())) {
            memoryCachedUiState = null
            return SportsUiState(
                isLoading = false,
                isEnabled = false,
                countryUnavailable = true
            )
        }
        if (configDao.getCacheMeta()?.eventsEnabled == false) {
            return SportsUiState(isLoading = false, isEnabled = false)
        }
        // descargado bien pero no hay nada que se emita en este país
        if (!configDao.getCacheMeta()?.eventsHash.isNullOrEmpty() && visibleEventRecords().isEmpty()) {
            return SportsUiState(isLoading = false, isEnabled = false, noEvents = true)
        }
        return null
    }

    private suspend fun currentLanguage(): String =
        configRepository.currentConfig().languageCode.trim().take(2).lowercase().ifBlank { "es" }

    private suspend fun currentCountryCode(): String =
        SportsCountrySupport.effectiveCountryCode(configRepository.currentConfig().countryCode)

    private fun peekEnabledCachedUiState(): SportsUiState? =
        memoryCachedUiState?.takeIf { it.isEnabled && !it.countryUnavailable }

    private suspend fun resolveEndpoints(): SportsApiUrls.Endpoints? {
        val countryCode = currentCountryCode()
        if (activeCountryCode != null && activeCountryCode != countryCode) {
            invalidateCountryCache()
        }
        activeCountryCode = countryCode
        return SportsApiUrls.endpointsFor(countryCode)
    }

    private suspend fun invalidateCountryCache() {
        memoryCachedUiState = null
        invalidateEventRecords()
        channelsFetchedAt = 0L
        sportsCatalogFetchedAt = 0L
        forgetOtherCountryEvents()
        cachedFeaturedRules = null
        cachedSportPriorityMap = null
        bumpConfigRevision()
    }

    private fun computeEventsContentHash(records: List<SportsEventRecord>): Long {
        var hash = 17L
        records.sortedBy { it.id }.forEach { event ->
            hash = 31 * hash + event.id
            hash = 31 * hash + event.fechaInicio.hashCode()
            hash = 31 * hash + event.fechaFin.hashCode()
            hash = 31 * hash + event.canal.hashCode()
            hash = 31 * hash + event.evento.hashCode()
            hash = 31 * hash + event.liga.hashCode()
            hash = 31 * hash + event.deporte.hashCode()
            hash = 31 * hash + event.genero.hashCode()
            hash = 31 * hash + event.eventoLocal.hashCode()
        }
        return hash
    }

    private suspend fun isEventsCacheStale(): Boolean {
        val meta = configDao.getCacheMeta()
        return meta == null ||
            System.currentTimeMillis() - meta.eventsFetchedAt > EVENTS_CACHE_TTL_MS ||
            eventRecords().isEmpty()
    }

    private suspend fun isTeamsCacheStale(): Boolean {
        val meta = configDao.getCacheMeta()
        return meta == null ||
            System.currentTimeMillis() - meta.teamsFetchedAt > TEAMS_CACHE_TTL_MS
    }

    /** La configuración guardada con la API antigua (o restaurada de una copia) pasa a los nombres nuevos. */
    private suspend fun upgradeConfig() {
        val priorities = configDao.getSportPriorities().sortedBy { it.sortOrder }.map { it.sportName }
        SportsConfigUpgrade.sportNames(priorities).takeIf { it != priorities }?.let { names ->
            configDao.replaceSportPriorities(
                names.mapIndexed { index, sport -> SportsSportPriorityEntity(sport, index + 1) }
            )
        }
        val filter = configDao.getFilterSports().sortedBy { it.sortOrder }.map { it.sportName }
        SportsConfigUpgrade.sportNames(filter).takeIf { it != filter }?.let { names ->
            configDao.replaceFilterSports(
                names.mapIndexed { index, sport -> SportsFilterSportEntity(sport, index + 1) }
            )
        }
        val rules = loadFeaturedRules().sortedBy { it.sortOrder }
        SportsConfigUpgrade.rules(rules).takeIf { it != rules }?.let { upgraded ->
            configDao.replaceFeaturedRules(upgraded.map(SportsFeaturedRuleEntity::fromRule))
        }
    }

    suspend fun ensureDefaultConfig() = withContext(Dispatchers.IO) {
        upgradeConfig()
        if (configDao.getSportPriorities().isNotEmpty()) return@withContext
        configDao.replaceSportPriorities(defaultSportPriorities())
        if (configDao.getFeaturedRules().isEmpty()) {
            configDao.replaceFeaturedRules(defaultFeaturedRules())
        }
    }

    suspend fun resetConfigAfterFreshInstall() = withContext(Dispatchers.IO) {
        configDao.deleteSportPriorities()
        configDao.deleteFilterSports()
        configDao.deleteFeaturedRules()
        eventDao.deleteAll()
        teamDao.deleteAll()
        leagueDao.deleteAll()

        val meta = configDao.getCacheMeta() ?: SportsCacheMetaEntity()
        configDao.upsertCacheMeta(
            meta.copy(
                eventsFetchedAt = 0L,
                teamsFetchedAt = 0L,
                eventsEnabled = true,
                eventsHash = "",
                teamsEnabled = true,
                selectedChannelsJson = "",
                featuredAutoRemindersEnabled = true
            )
        )

        memoryCachedUiState = null
        memoryEventRecords = null
        searchableEvents = null
        cachedFeaturedRules = null
        cachedSportPriorityMap = null
        configRevision = 0L
        channelsFetchedAt = 0L
        sportsCatalogFetchedAt = 0L
        sportsChannelsRepository.invalidateCaches()
        ensureDefaultConfig()
    }

    private suspend fun loadSportPriorityMap(): Map<String, Int> =
        configDao.getSportPriorities().associate { it.sportName to it.sortOrder }

    private suspend fun loadFeaturedRules(): List<SportsFeaturedRule> =
        configDao.getFeaturedRules().map { it.toRule() }

    private fun defaultSportPriorities(): List<SportsSportPriorityEntity> = listOf(
        "Fútbol",
        "Baloncesto",
        "Fórmula 1",
        "MotoGP",
        "Tenis"
    ).mapIndexed { index, sport ->
        SportsSportPriorityEntity(sportName = sport, sortOrder = index + 1)
    }

    private fun defaultFeaturedRules(): List<SportsFeaturedRuleEntity> = listOf(
        SportsFeaturedRule(
            id = UUID.randomUUID().toString(),
            deporte = "Fútbol",
            torneo = "",
            evento = "Atlético de Madrid",
            excluirJuveniles = true,
            excluirFemeninos = true,
            terminaConInferior = false,
            sortOrder = 1
        ),
        SportsFeaturedRule(
            id = UUID.randomUUID().toString(),
            deporte = "Fútbol",
            torneo = "",
            evento = "España",
            excluirJuveniles = true,
            excluirFemeninos = true,
            terminaConInferior = false,
            sortOrder = 2
        ),
        SportsFeaturedRule(
            id = UUID.randomUUID().toString(),
            deporte = "Fórmula 1",
            torneo = "",
            evento = "",
            excluirJuveniles = true,
            excluirFemeninos = true,
            terminaConInferior = false,
            sortOrder = 3
        )
    ).map(SportsFeaturedRuleEntity::fromRule)

    private fun SportsTeamRecord.toEntity(fetchedAt: Long): SportsTeamEntity = SportsTeamEntity(
        storageId = storageId,
        apiId = id,
        nombre = nombre,
        imagen = imagen,
        equipo = equipo,
        deporteJson = SportsJsonLists.encode(deporte),
        ligaIdsJson = SportsJsonLists.encode(ligaIds),
        traducirA = traducirA,
        fetchedAt = fetchedAt
    )

    private fun SportsLeagueRecord.toEntity(fetchedAt: Long): SportsLeagueEntity = SportsLeagueEntity(
        id = id,
        nombre = nombre,
        imagen = imagen,
        equipo = equipo,
        deporteJson = SportsJsonLists.encode(deporte),
        ligaIdsJson = SportsJsonLists.encode(ligaIds),
        traducirA = traducirA,
        fetchedAt = fetchedAt
    )

    companion object {
        private const val TAG = "SportsRepository"
        private const val EVENTS_CACHE_TTL_MS = 60 * 1000L
        private const val CHANNELS_CACHE_TTL_MS = 60 * 60 * 1000L
        private const val SPORTS_CATALOG_CACHE_TTL_MS = 60 * 60 * 1000L
        private const val TEAMS_CACHE_TTL_MS = 24 * 60 * 60 * 1000L
        private const val LIVE_TICK_MIN_MS = 5_000L
        private const val LIVE_TICK_MAX_MS = 60_000L
    }
}
