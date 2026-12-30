package com.trama.trama.ui.fragments

import android.os.Handler
import android.os.Looper
import android.view.View
import com.trama.trama.ui.common.TopBarScrim
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.repository.HomeLiveRepository
import com.trama.trama.data.repository.HomeTmdbContent
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.onEach
import com.trama.trama.databinding.FragmentHomeBinding
import com.trama.trama.databinding.ItemHomeFeedHeaderBinding
import com.trama.trama.ui.catalog.CategoryRowSharedPool
import com.trama.trama.ui.common.DelayedLoadingIndicator
import com.trama.trama.ui.common.HorizontalRecyclerViewHelper
import com.trama.trama.ui.common.NestedScrollTouchHelper
import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.home.HomeCarouselImageLoader
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.adapter.HomeCarouselAdapter
import com.trama.trama.ui.home.adapter.HomeCategoryRowsAdapter
import com.trama.trama.ui.home.adapter.HomeFeedHeaderAdapter
import com.trama.trama.ui.home.adapter.HomeFeedLoadingFooterAdapter
import com.trama.trama.ui.home.adapter.HomePosterAdapter
import com.trama.trama.ui.home.adapter.HomeSliderAdapter
import com.trama.trama.ui.home.model.HomeCarouselItem
import com.trama.trama.ui.home.model.HomeCatalogPreview
import com.trama.trama.ui.home.model.HomePosterItem
import com.trama.trama.ui.home.model.HomeSliderItem
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeFragment : BaseFragment<FragmentHomeBinding>(FragmentHomeBinding::inflate) {

    private val handler = Handler(Looper.getMainLooper())
    private val carouselSnapHelper = PagerSnapHelper()
    private var carouselScrollRunnable: Runnable? = null
    private var headerBinding: ItemHomeFeedHeaderBinding? = null
    private var headerInfrastructureReady = false
    private var sliderScrollListener: RecyclerView.OnScrollListener? = null
    private var carouselItemsJob: Job? = null
    private var homeContentLoadJob: Job? = null
    private var homeInvalidationReloadJob: Job? = null
    private var carouselReloadJob: Job? = null
    private var carouselContentSignature: String? = null
    private var boundHeaderRoot: View? = null
    private var categoryRowsAdapter: HomeCategoryRowsAdapter? = null
    private var loadingFooterAdapter: HomeFeedLoadingFooterAdapter? = null
    private var sliderAdapter: HomeSliderAdapter? = null
    private var liveChannelOffset = 0
    private var liveChannelLoading = false
    private var liveChannelExhausted = false
    private val liveChannelEntries = mutableListOf<TvGuideChannelEntry>()
    private var liveSliderGeneration = 0
    private var categorySectionsLoading = false
    private var categoryPrefetchJob: Job? = null
    private var isNearFeedBottom = false
    private var feedScrollListenerAttached = false
    private var pendingCatalogReload = false
    /** [refreshPlaybackProgress] pedido mientras `headerBinding` era `null` (p. ej. justo al volver
     *  de otra pantalla, antes de que el RecyclerView reenlace la cabecera) — sin esto el aviso de
     *  "hay progreso nuevo" se perdía para siempre y Seguir Viendo/Mi Lista se quedaban con la
     *  caché vieja hasta reiniciar la app. Se reintenta en cuanto [onHeaderBound] vuelve a enlazar. */
    private var pendingPlaybackProgressRefresh = false
    private var lastHandledCatalogRevision = 0L
    private var lastHandledEpgRevision = 0L
    private var liveSliderStale = false
    private var liveForceGuideRefresh = false
    private var categoryScrollLoadJob: Job? = null
    private var feedUiActive = false
    private var headerCarouselLoading: DelayedLoadingIndicator? = null
    private var headerCarouselLoaderJob: Job? = null
    private var headerCarouselAwaitingContent = false
    private var awaitingInitialSync = false

    override fun initComponents() {
        TopBarScrim.observe(this) { updateTopBarScrim() }
        feedUiActive = true
        setupFeedList()
        observeCatalogInvalidation()
        observeMyListChanges()
        observeWatchHistoryChanges()
        observeEpgRevisions()
        observeInitialSync()
    }

    /**
     * Justo tras restaurar un backup (o en una instalación nueva) puede haber playlists
     * habilitadas cuya caché de catálogo está vacía/recién purgada. Antes esto ocultaba todo el
     * contenido de Inicio (carrusel, canales, filas "top") y lo sustituía por un indicador de
     * carga a pantalla completa mientras
     * [com.trama.trama.data.repository.PlaylistUpdateCoordinator.initialSyncInProgress] estaba a
     * true - daba sensación de pantalla colgada. Ahora, igual que en Cine/Series, se deja el
     * contenido (el anterior, a la espera del reload real) tal cual; el aviso lo da la banda global
     * de sincronización de la Activity (SyncBannerView).
     */
    private fun observeInitialSync() {
        val coordinator = TramaApplication.from(requireContext().applicationContext)
            .container
            .playlistUpdateCoordinator
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                coordinator.initialSyncInProgress.collect { inProgress ->
                    val wasAwaiting = awaitingInitialSync
                    awaitingInitialSync = inProgress
                    if (!inProgress && wasAwaiting) {
                        // La sincronización inicial acaba de terminar: el contenido real ya está
                        // en Room, toca recargar de verdad (misma vía que una invalidación de
                        // catálogo normal).
                        requestCatalogReload()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPlaybackProgress()
        resumeLiveSliderOnReturn()
        val revision = appContainerOrNull()?.playlistCatalogInvalidator?.currentRevision() ?: return
        TramaLog.d(
            TAG,
            "[SLIDER-DIAG] onResume: revision=$revision lastHandled=$lastHandledCatalogRevision"
        )
        if (revision > lastHandledCatalogRevision) {
            lastHandledCatalogRevision = revision
            TramaLog.d(TAG, "[SLIDER-DIAG] onResume -> requestCatalogReload (revision avanzó)")
            requestCatalogReload()
        }
    }

    private fun observeMyListChanges() {
        val repository = appContainerOrNull()?.myListRepository ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.changes().collect {
                    refreshMyListRow()
                }
            }
        }
    }

    /**
     * El slider de inicio marca `epgLoaded = true` tras un único intento por canal, aunque la
     * fuente EPG de una lista recién añadida aún no haya terminado de descargarse/mirror-earse a
     * Room (eso ocurre en segundo plano). Sin esto, esos canales se quedan sin EPG hasta recargar
     * el Home entero. Al igual que TvViewModel, reintenta (forzando) el rango visible cuando el
     * índice EPG cambia de revisión.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun observeEpgRevisions() {
        val tvEpgService = appContainerOrNull()?.tvEpgService ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Con varias listas, sus fuentes EPG pueden terminar de cargar en momentos
                // distintos y disparar varias revisiones seguidas en ráfaga; sin el debounce,
                // cada una forzaba un reenriquecido completo del rango visible, lo que se veía
                // como el slider "recargándose" repetidamente. El debounce las colapsa en un
                // único reenriquecido tras el último cambio.
                //
                // BUG introducido por ese mismo debounce: indexRevisions es un StateFlow, así que
                // CUALQUIER suscriptor nuevo recibe primero su valor actual, aunque no haya
                // cambiado. repeatOnLifecycle(STARTED) crea una suscripción nueva cada vez que el
                // Fragment vuelve a STARTED (p. ej. al volver del reproductor) — con el debounce,
                // ese valor "de bienvenida" simplemente tarda 2s en procesarse en vez de
                // ignorarse, así que 2s después de CUALQUIER vuelta a Inicio se forzaba un
                // reenriquecido del slider visible aunque el EPG no hubiera cambiado. Se filtra
                // igual que lastHandledCatalogRevision: solo se actúa si el valor es más nuevo que
                // el último que ya procesamos en esta instancia del Fragment.
                tvEpgService.indexRevisions.onEach {
                    TramaLog.d(TAG, "[SLIDER-DIAG] indexRevisions emitió (pre-debounce) valor=$it")
                }.debounce(EPG_REVISION_DEBOUNCE_MS).collect {
                    if (it <= lastHandledEpgRevision) {
                        TramaLog.d(TAG, "[SLIDER-DIAG] indexRevisions=$it ya procesado, se ignora")
                        return@collect
                    }
                    lastHandledEpgRevision = it
                    TramaLog.d(TAG, "[SLIDER-DIAG] indexRevisions -> enrichVisibleSliderItems(force=true) valor=$it")
                    if (liveChannelEntries.isEmpty() || !canUpdateFeedUi()) return@collect
                    headerBinding?.slider?.let { enrichVisibleSliderItems(it, force = true) }
                }
            }
        }
    }

    private fun refreshMyListRow() {
        if (!canUpdateFeedUi() || headerBinding == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            val preview = appContainerOrNull()?.homeCatalogRepository?.refreshMyListPreview()
                ?: return@launch
            if (canUpdateFeedUi() && headerBinding != null) {
                bindPreview(preview)
            }
        }
    }

    private fun refreshPlaybackProgress() {
        if (!canUpdateFeedUi() || headerBinding == null) {
            pendingPlaybackProgressRefresh = true
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val container = appContainerOrNull() ?: return@launch
            withContext(Dispatchers.IO) {
                container.homeCatalogRepository.refreshPlaybackProgressCache()
            }
            if (!canUpdateFeedUi() || headerBinding == null) {
                pendingPlaybackProgressRefresh = true
                return@launch
            }
            container.homeCatalogRepository.peekPreview()?.let { bindPreview(it) }
            container.homeCatalogRepository.peekSections()?.let { sections ->
                categoryRowsAdapter?.submitSections(sections)
            }
            refreshAllPosterProgressBars()
        }
    }

    private fun refreshAllPosterProgressBars() {
        val header = headerBinding ?: return
        listOf(
            header.topMovies,
            header.topSeries,
            header.newReleases,
            header.newReleasesSeries,
            header.continueWatching,
            header.myList
        ).forEach { recyclerView ->
            (recyclerView.adapter as? HomePosterAdapter)?.refreshProgressBars()
        }
        categoryRowsAdapter?.refreshProgressBars()
    }

    private fun observeWatchHistoryChanges() {
        val repository = appContainerOrNull()?.watchHistoryRepository ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.changes().collect {
                    refreshPlaybackProgress()
                }
            }
        }
    }

    private fun canUpdateFeedUi(): Boolean {
        return feedUiActive && isAdded && bindingOrNull != null
    }

    private fun appContainerOrNull() = context?.let {
        TramaApplication.from(it.applicationContext).container
    }

    private fun setupFeedList() {
        val watchHistoryRepository = TramaApplication
            .from(requireContext().applicationContext)
            .container
            .watchHistoryRepository
        categoryRowsAdapter = HomeCategoryRowsAdapter(watchHistoryRepository)
        loadingFooterAdapter = HomeFeedLoadingFooterAdapter()
        val headerAdapter = HomeFeedHeaderAdapter(::onHeaderBound)
        val concatAdapter = ConcatAdapter(
            headerAdapter,
            categoryRowsAdapter!!,
            loadingFooterAdapter!!
        )
        binding.homeFeedList.layoutManager = LinearLayoutManager(requireContext())
        binding.homeFeedList.adapter = concatAdapter
        binding.homeFeedList.itemAnimator = null
        binding.homeFeedList.setItemViewCacheSize(6)
        setupCategorySectionsScrollListener()
    }

    private fun onHeaderBound(header: ItemHomeFeedHeaderBinding) {
        val isNewHeaderView = boundHeaderRoot !== header.root
        boundHeaderRoot = header.root
        headerBinding = header
        if (isNewHeaderView) {
            headerCarouselLoading?.cancel()
            headerCarouselLoading = null
            headerCarouselAwaitingContent = false
            prepareStaticPosterRows()
            attachHeaderNestedAdapters()
        }
        val infrastructureWasReady = headerInfrastructureReady
        ensureHeaderInfrastructure()
        restoreHeaderContent()
        if (pendingCatalogReload && infrastructureWasReady) {
            pendingCatalogReload = false
            binding.homeFeedList.post {
                if (canUpdateFeedUi() && headerBinding != null) reloadHomeAfterInvalidation()
            }
        }
        if (pendingPlaybackProgressRefresh) {
            pendingPlaybackProgressRefresh = false
            refreshPlaybackProgress()
        }
    }

    private fun ensureHeaderInfrastructure() {
        val firstRun = !headerInfrastructureReady
        if (firstRun) {
            headerInfrastructureReady = true
            setupCarouselInfrastructure()
        }
        setupSliderInfrastructure()
        if (!firstRun) return
        binding.homeFeedList.post {
            if (!canUpdateFeedUi() || headerBinding == null) return@post
            if (liveSliderStale || pendingCatalogReload) {
                pendingCatalogReload = false
                reloadHomeAfterInvalidation()
            } else {
                loadHomeContent()
            }
        }
    }

    private fun attachHeaderNestedAdapters() {
        val header = headerBinding ?: return
        if (sliderAdapter == null) {
            sliderAdapter = HomeSliderAdapter(onChannelClick = ::playLiveChannel)
        }
        if (header.slider.layoutManager == null) {
            header.slider.layoutManager = horizontalLayoutManager()
        }
        HorizontalRecyclerViewHelper.prepare(header.slider)
        if (header.slider.adapter !== sliderAdapter) {
            header.slider.adapter = sliderAdapter
        }
        if (header.carousel.layoutManager == null) {
            header.carousel.layoutManager = LinearLayoutManager(
                requireContext(),
                LinearLayoutManager.HORIZONTAL,
                false
            )
        }
        HorizontalRecyclerViewHelper.prepare(
            header.carousel,
            horizontalBias = NestedScrollTouchHelper.PAGER_HORIZONTAL_BIAS
        )
        if (header.carousel.adapter == null) {
            header.carousel.adapter = HomeCarouselAdapter()
        }
        ensureCarouselPaging(header)
    }

    private fun ensureCarouselPaging(header: ItemHomeFeedHeaderBinding) {
        if (header.carousel.layoutManager == null) {
            header.carousel.layoutManager = LinearLayoutManager(
                requireContext(),
                LinearLayoutManager.HORIZONTAL,
                false
            )
        }
        carouselSnapHelper.attachToRecyclerView(header.carousel)
    }

    private fun restoreHeaderContent() {
        val header = headerBinding ?: return
        attachHeaderNestedAdapters()
        bindTopTmdbContent(appContainerOrNull()?.homeTmdbRepository?.peekCached())
        restoreCarouselFromState()
        restoreSliderFromState()
        bindCachedContentIfAvailable()
        refreshHeaderTopSpacer()
        refreshNestedPosterRows(header)
    }

    private fun restoreSliderFromState() {
        // Igual que restoreCarouselFromState(): si ya hay contenido real, se mantiene visible
        // sin importar que haya una recarga pendiente (liveSliderStale) — esa recarga, en curso
        // por otra vía, lo sustituirá de una sola vez cuando esté lista.
        if (sliderAdapter?.hasRealContent() == true) {
            val header = headerBinding ?: return
            updateLiveSectionVisibility(true)
            requestNestedRowLayout(header.slider)
            resumeLiveSliderOnReturn()
            return
        }
        if (liveSliderStale || pendingCatalogReload) {
            hideLiveSlider()
            return
        }
        if (!headerInfrastructureReady) {
            showSliderSkeletons()
        } else {
            hideLiveSlider()
        }
    }

    private fun restoreCarouselFromState() {
        val header = headerBinding ?: return
        val carouselAdapter = header.carousel.adapter as? HomeCarouselAdapter
        if (carouselAdapter != null && carouselAdapter.itemCount > 0) {
            header.carousel.isVisible = true
            updateHeaderTopSpacer(hasCarousel = true)
            headerCarouselAwaitingContent = false
            headerCarouselLoading?.cancel()
            return
        }
        val cachedCarousel = appContainerOrNull()?.homeCarouselRepository?.peekCachedItems()
        if (!cachedCarousel.isNullOrEmpty()) {
            showCarousel(cachedCarousel)
        } else if (!header.carousel.isVisible) {
            hideCarousel()
        }
    }

    private fun refreshNestedPosterRows(header: ItemHomeFeedHeaderBinding) {
        listOf(
            header.slider,
            header.topMovies,
            header.topSeries,
            header.newReleases,
            header.newReleasesSeries,
            header.continueWatching,
            header.myList
        ).forEach(::requestNestedRowLayout)
    }

    private fun requestNestedRowLayout(recyclerView: RecyclerView) {
        if (!canUpdateFeedUi() || (recyclerView.adapter?.itemCount ?: 0) == 0) return
        recyclerView.post {
            if (canUpdateFeedUi() && recyclerView.isAttachedToWindow) {
                recyclerView.requestLayout()
            }
        }
    }

    private fun runOnFeedListWhenLayoutSafe(block: () -> Unit) {
        if (!canUpdateFeedUi()) return
        val feedList = bindingOrNull?.homeFeedList ?: return
        if (!feedList.isAttachedToWindow) return
        fun executeSafely() {
            if (!canUpdateFeedUi()) return
            try {
                block()
            } catch (_: IllegalStateException) {
            }
        }
        if (feedList.isComputingLayout) {
            feedList.post {
                if (canUpdateFeedUi() && feedList.isAttachedToWindow) {
                    executeSafely()
                }
            }
        } else {
            executeSafely()
        }
    }

    private fun showSliderSkeletons() {
        updateLiveSectionVisibility(true)
        bindLiveSlider(
            HomeSliderItem.skeletons(HomeLiveRepository.SLIDER_PAGE_SIZE)
        )
    }

    private fun bindCachedContentIfAvailable() {
        val repository = appContainerOrNull()?.homeCatalogRepository ?: return
        repository.peekPreview()?.let { bindPreview(it) }
        repository.peekSections()?.let { bindCategorySections(it) }
    }

    private fun loadHomeContent(forceLiveRefresh: Boolean = false) {
        val refreshGuide = forceLiveRefresh || liveForceGuideRefresh
        val rebuildLiveSlider = forceLiveRefresh || liveSliderStale
        TramaLog.d(
            TAG,
            "[SLIDER-DIAG] loadHomeContent: forceLiveRefresh=$forceLiveRefresh " +
                "refreshGuide=$refreshGuide rebuildLiveSlider=$rebuildLiveSlider"
        )
        if (refreshGuide) {
            liveForceGuideRefresh = false
        }
        homeContentLoadJob?.cancel()
        homeContentLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val container = appContainerOrNull() ?: return@launch
            val catalogRepository = container.homeCatalogRepository
            val liveRepository = container.homeLiveRepository

            resetLiveChannelPagination()
            categorySectionsLoading = false
            isNearFeedBottom = false
            updateCategorySectionsLoadingFooter()
            // Si el slider ya tiene canales reales visibles, se mantiene tal cual hasta que
            // lleguen los datos nuevos — bindLiveSlider() los sustituye de una sola vez más
            // abajo. Los esqueletos de carga solo tienen sentido cuando todavía no hay nada
            // que mostrar (arranque inicial o slider vacío).
            updateLiveSectionVisibility(true)
            if (sliderAdapter?.hasRealContent() != true) {
                showSliderSkeletons()
            }

            var hasLiveContent = false
            coroutineScope {
                val livePageDeferred = async {
                    runCatching {
                        liveRepository.loadFirstPageFast(
                            limit = HomeLiveRepository.SLIDER_PAGE_SIZE,
                            forceRefresh = refreshGuide
                        )
                    }.getOrDefault(HomeLiveRepository.HomeLivePage(emptyList(), emptyList()))
                }

                val catalogDeferred = async {
                    val preview = catalogRepository.peekPreview()
                        ?: runCatching { catalogRepository.loadPreview() }
                            .getOrDefault(
                                HomeCatalogPreview(emptyList(), emptyList(), emptyList(), emptyList())
                            )
                    Pair(preview, catalogRepository)
                }

                val tmdbDeferred = async {
                    runCatching {
                        container.homeTmdbRepository.loadTopContent()
                    }.getOrDefault(HomeTmdbContent(enabled = false, topMovies = emptyList(), topSeries = emptyList()))
                }

                if (!canUpdateFeedUi() || headerBinding == null) return@coroutineScope

                val firstLivePage = livePageDeferred.await()
                val firstLiveItems = firstLivePage.items
                if (firstLiveItems.isNotEmpty()) {
                    liveChannelEntries.clear()
                    liveChannelEntries.addAll(firstLivePage.entries)
                    bindLiveSlider(firstLiveItems)
                    updateLiveSectionVisibility(true)
                    liveChannelOffset = firstLiveItems.size
                    liveChannelExhausted =
                        firstLiveItems.size < HomeLiveRepository.SLIDER_PAGE_SIZE
                    headerBinding?.slider?.post {
                        headerBinding?.slider?.let { enrichVisibleSliderItems(it) }
                    }
                    hasLiveContent = true
                } else if (rebuildLiveSlider) {
                    val retryPage = runCatching {
                        liveRepository.loadFirstPageFast(
                            limit = HomeLiveRepository.SLIDER_PAGE_SIZE,
                            forceRefresh = true
                        )
                    }.getOrDefault(HomeLiveRepository.HomeLivePage(emptyList(), emptyList()))
                    if (retryPage.items.isNotEmpty()) {
                        liveChannelEntries.clear()
                        liveChannelEntries.addAll(retryPage.entries)
                        bindLiveSlider(retryPage.items)
                        updateLiveSectionVisibility(true)
                        liveChannelOffset = retryPage.items.size
                        liveChannelExhausted =
                            retryPage.items.size < HomeLiveRepository.SLIDER_PAGE_SIZE
                        headerBinding?.slider?.post {
                            headerBinding?.slider?.let { enrichVisibleSliderItems(it) }
                        }
                        hasLiveContent = true
                    } else {
                        bindLiveSlider(emptyList())
                        updateLiveSectionVisibility(false)
                        liveChannelExhausted = true
                    }
                } else {
                    bindLiveSlider(emptyList())
                    updateLiveSectionVisibility(false)
                    liveChannelExhausted = true
                }
                hideSliderLoading()

                if (!canUpdateFeedUi() || headerBinding == null) return@coroutineScope

                val (preview, catalogRepo) = catalogDeferred.await()
                bindPreview(preview)
                bindTopTmdbContent(tmdbDeferred.await())
                val hasSections = loadCategorySectionsProgressively(catalogRepo)
                updateHomeEmptyState(hasLiveContent || !preview.isEmpty() || hasSections)
            }

            reloadCarouselIfHeaderStillMissing()
        }
    }

    private suspend fun loadCategorySectionsProgressively(
        catalogRepository: com.trama.trama.data.repository.HomeCatalogRepository? = null
    ): Boolean {
        val catalogRepo = catalogRepository ?: appContainerOrNull()?.homeCatalogRepository ?: return false
        val cached = catalogRepo.peekSections()

        val sections = when {
            cached != null && catalogRepo.isSectionsFullyLoaded() -> cached
            else -> runCatching {
                catalogRepo.loadInitialCategorySections()
            }.getOrDefault(emptyList())
        }

        if (!canUpdateFeedUi() || headerBinding == null) return sections.isNotEmpty()

        if (sections.isNotEmpty()) {
            bindCategorySections(sections)
        }

        if (catalogRepo.hasMoreSections()) {
            prefetchCategoryBatches()
        }

        return sections.isNotEmpty() || catalogRepo.hasMoreSections()
    }

    /**
     * Estado de "sin contenido" del Inicio: solo depende de TV/VOD (playlists), nunca de TMDB
     * (que es contenido promocional externo, no IPTV real). Se recalcula en cada carga, así que
     * se oculta solo en cuanto vuelva a haber contenido, sin reiniciar la app.
     */
    private fun updateHomeEmptyState(hasIptvContent: Boolean) {
        val binding = bindingOrNull ?: return
        binding.homeEmptyBanner.setMessage(getString(R.string.home_no_content))
        binding.homeEmptyBanner.isVisible = !hasIptvContent
        binding.homeFeedList.isVisible = hasIptvContent
    }

    private fun prefetchCategoryBatches() {
        if (!canUpdateFeedUi()) return
        val repository = appContainerOrNull()?.homeCatalogRepository ?: return
        if (!repository.hasMoreSections()) return

        categoryPrefetchJob?.cancel()
        categoryPrefetchJob = viewLifecycleOwner.lifecycleScope.launch {
            repeat(CatalogConstants.INITIAL_PREFETCH_BATCHES) {
                if (!canUpdateFeedUi() || headerBinding == null || !repository.hasMoreSections()) return@launch
                val moreSections = runCatching {
                    repository.loadNextCategorySectionBatch()
                }.getOrDefault(emptyList())
                if (!canUpdateFeedUi() || headerBinding == null) return@launch
                if (moreSections.isEmpty()) return@launch
                appendCategorySections(moreSections)
            }
        }
    }

    private fun loadMoreCategorySectionsIfNeeded() {
        if (!canUpdateFeedUi()) return
        val repository = appContainerOrNull()?.homeCatalogRepository ?: return
        if (categorySectionsLoading || !repository.hasMoreSections() || !isNearFeedBottom) {
            return
        }
        categoryPrefetchJob?.cancel()
        categorySectionsLoading = true
        updateCategorySectionsLoadingFooter()
        categoryScrollLoadJob?.cancel()
        categoryScrollLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val moreSections = runCatching {
                repository.loadNextCategorySectionBatch()
            }.getOrDefault(emptyList())
            if (canUpdateFeedUi() && headerBinding != null && moreSections.isNotEmpty()) {
                appendCategorySections(moreSections)
            }
            categorySectionsLoading = false
            if (canUpdateFeedUi()) {
                updateCategorySectionsLoadingFooter()
                if (isNearFeedBottom && repository.hasMoreSections()) {
                    loadMoreCategorySectionsIfNeeded()
                }
            }
        }
    }

    private fun updateCategorySectionsLoadingFooter() {
        if (!canUpdateFeedUi() || loadingFooterAdapter == null) return
        val repository = appContainerOrNull()?.homeCatalogRepository ?: return
        val show = isNearFeedBottom && categorySectionsLoading && repository.hasMoreSections()
        runOnFeedListWhenLayoutSafe {
            loadingFooterAdapter?.setVisible(show)
        }
    }

    // ---- Degradado de la cabecera (logo + menú) ----

    /**
     * Con el logo sobre el carrusel principal basta el degradado suave de siempre. Un poco antes de
     * que el carrusel termine de salir por arriba (o, sin carrusel, al desplazar la lista) se funde
     * un degradado de negro a transparente para que el logo siga legible sobre pósters y texto.
     */
    private fun updateTopBarScrim() {
        val bar = activity?.findViewById<View>(com.trama.trama.R.id.header) ?: return
        val list = bindingOrNull?.homeFeedList ?: return
        val carousel = headerBinding?.carousel
        val headerRoot = boundHeaderRoot
        val lead = (TOP_BAR_SCRIM_LEAD_DP * resources.displayMetrics.density).toInt()
        val scrolledAway = if (carousel != null && carousel.isVisible && headerRoot != null &&
            headerRoot.isAttachedToWindow
        ) {
            headerRoot.top + carousel.bottom < bar.height + lead
        } else {
            list.computeVerticalScrollOffset() > bar.height / 2
        }
        TopBarScrim.set(this, scrolledAway)
    }

    private fun updateNearFeedBottom(recyclerView: RecyclerView) {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        val total = recyclerView.adapter?.itemCount ?: 0
        isNearFeedBottom = total > 0 && lastVisible >= total - CatalogConstants.FEED_BOTTOM_THRESHOLD
    }

    private fun setupCategorySectionsScrollListener() {
        if (feedScrollListenerAttached) return
        feedScrollListenerAttached = true
        binding.homeFeedList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updateTopBarScrim()
                if (!canUpdateFeedUi()) return
                updateNearFeedBottom(recyclerView)
                updateCategorySectionsLoadingFooter()
                if (dy > 0 && isNearFeedBottom) {
                    loadMoreCategorySectionsIfNeeded()
                }
            }
        })
    }

    private fun updateLiveSectionVisibility(visible: Boolean) {
        val header = headerBinding ?: return
        header.liveSectionTitle.isVisible = visible
        header.slider.isVisible = visible
        header.root.findViewById<View>(R.id.liveSection)?.isVisible = visible
    }

    private fun isCarouselHeaderVisible(): Boolean {
        val header = headerBinding ?: return false
        if (!header.carousel.isVisible) return false
        val adapter = header.carousel.adapter as? HomeCarouselAdapter ?: return false
        return adapter.itemCount > 0
    }

    private suspend fun hasMovieSourcesForCarousel(): Boolean {
        return appContainerOrNull()?.catalogRepository?.hasMovieSources() == true
    }

    private fun beginHeaderCarouselLoading() {
        if (isCarouselHeaderVisible()) {
            headerCarouselAwaitingContent = false
            headerCarouselLoading?.cancel()
            return
        }
        headerCarouselLoaderJob?.cancel()
        headerCarouselLoaderJob = viewLifecycleOwner.lifecycleScope.launch {
            if (!hasMovieSourcesForCarousel()) {
                headerCarouselAwaitingContent = false
                headerCarouselLoading?.cancel()
                return@launch
            }
            if (!canUpdateFeedUi() || headerBinding == null || isCarouselHeaderVisible()) return@launch
            headerCarouselAwaitingContent = true
            val header = headerBinding ?: return@launch
            if (headerCarouselLoading == null) {
                headerCarouselLoading = DelayedLoadingIndicator(header.headerCarouselLoadingIndicator)
                    .also { it.attach(viewLifecycleOwner.lifecycleScope) }
            }
            headerCarouselLoading?.show(viewLifecycleOwner.lifecycleScope)
        }
    }

    private fun completeHeaderCarouselLoadAttempt() {
        headerCarouselAwaitingContent = false
        headerCarouselLoading?.hide()
    }

    private fun reloadCarouselIfHeaderStillMissing() {
        if (!canUpdateFeedUi() || headerBinding == null) return
        if (isCarouselHeaderVisible()) {
            headerCarouselAwaitingContent = false
            headerCarouselLoading?.cancel()
            return
        }
        if (carouselItemsJob?.isActive == true || carouselReloadJob?.isActive == true) return
        viewLifecycleOwner.lifecycleScope.launch {
            headerCarouselLoaderJob?.join()
            if (!hasMovieSourcesForCarousel()) {
                headerCarouselAwaitingContent = false
                headerCarouselLoading?.cancel()
                return@launch
            }
            if (!canUpdateFeedUi() || headerBinding == null || isCarouselHeaderVisible()) return@launch
            if (!headerCarouselAwaitingContent) return@launch
            reloadCarousel()
        }
    }

    private fun hideSliderLoading() {
        val indicator = headerBinding?.sliderLoadingIndicator ?: return
        indicator.isVisible = false
        headerBinding?.sliderLoadingContainer?.isVisible = false
    }

    private fun observeCatalogInvalidation() {
        val invalidator = TramaApplication.from(requireContext().applicationContext)
            .container
            .playlistCatalogInvalidator
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                invalidator.revision.collect { revision ->
                    TramaLog.d(
                        TAG,
                        "[SLIDER-DIAG] invalidator.revision emitió $revision " +
                            "(lastHandled=$lastHandledCatalogRevision)"
                    )
                    if (revision <= lastHandledCatalogRevision) return@collect
                    lastHandledCatalogRevision = revision
                    TramaLog.d(TAG, "[SLIDER-DIAG] revision -> requestCatalogReload")
                    requestCatalogReload()
                }
            }
        }
    }

    private fun requestCatalogReload() {
        liveSliderStale = true
        pendingCatalogReload = true
        if (!canUpdateFeedUi() || headerBinding == null) return
        scheduleInvalidationReload()
    }

    private fun scheduleInvalidationReload() {
        homeInvalidationReloadJob?.cancel()
        homeInvalidationReloadJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(HOME_INVALIDATION_DEBOUNCE_MS)
            if (!canUpdateFeedUi() || headerBinding == null) return@launch
            pendingCatalogReload = false
            reloadHomeAfterInvalidation()
        }
    }

    private fun reloadHomeAfterInvalidation() {
        TramaLog.d(TAG, "[SLIDER-DIAG] reloadHomeAfterInvalidation ejecutándose")
        if (!canUpdateFeedUi() || headerBinding == null) {
            pendingCatalogReload = true
            return
        }
        liveSliderStale = true
        liveForceGuideRefresh = true
        appContainerOrNull()?.homeLiveRepository?.invalidateCache()
        categoryPrefetchJob?.cancel()
        categoryScrollLoadJob?.cancel()
        homeContentLoadJob?.cancel()
        carouselReloadJob?.cancel()
        runOnFeedListWhenLayoutSafe {
            categoryRowsAdapter?.submitSections(emptyList())
        }
        // Si ya hay un carrusel con contenido, se mantiene visible hasta que el nuevo lo
        // sustituya en `showCarousel()` — los tres puntos de carga solo tienen sentido cuando
        // todavía no hay nada que mostrar (p. ej. la primera lista que se añade).
        if (!isCarouselHeaderVisible()) {
            hideCarousel()
            beginHeaderCarouselLoading()
            carouselContentSignature = null
        }
        carouselItemsJob?.cancel()
        carouselItemsJob = null
        loadHomeContent(forceLiveRefresh = true)
        ensureCarouselSubscription()
    }

    private fun hideLiveSlider() {
        if (!canUpdateFeedUi()) return
        resetLiveChannelPagination()
        sliderAdapter?.submitItems(emptyList())
        hideSliderLoading()
        updateLiveSectionVisibility(false)
    }

    private fun reloadCarousel() {
        carouselReloadJob?.cancel()
        carouselReloadJob = viewLifecycleOwner.lifecycleScope.launch {
            if (!hasMovieSourcesForCarousel()) {
                hideCarousel()
                completeHeaderCarouselLoadAttempt()
                return@launch
            }
            if (isCarouselHeaderVisible()) {
                completeHeaderCarouselLoadAttempt()
                return@launch
            }
            beginHeaderCarouselLoading()
            ensureCarouselSubscription()
        }
    }

    override fun onDestroyView() {
        feedUiActive = false
        stopCarouselAutoScroll()
        carouselSnapHelper.attachToRecyclerView(null)
        handler.removeCallbacksAndMessages(null)
        carouselItemsJob?.cancel()
        carouselItemsJob = null
        homeContentLoadJob?.cancel()
        homeContentLoadJob = null
        homeInvalidationReloadJob?.cancel()
        homeInvalidationReloadJob = null
        carouselReloadJob?.cancel()
        carouselReloadJob = null
        categoryPrefetchJob?.cancel()
        categoryPrefetchJob = null
        categoryScrollLoadJob?.cancel()
        categoryScrollLoadJob = null
        feedScrollListenerAttached = false
        headerInfrastructureReady = false
        isNearFeedBottom = false
        categorySectionsLoading = false
        boundHeaderRoot = null
        headerBinding = null
        headerCarouselLoaderJob?.cancel()
        headerCarouselLoaderJob = null
        headerCarouselLoading?.cancel()
        headerCarouselLoading = null
        headerCarouselAwaitingContent = false
        categoryRowsAdapter = null
        loadingFooterAdapter = null
        sliderAdapter = null
        sliderScrollListener = null
        binding.homeFeedList.clearOnScrollListeners()
        binding.homeFeedList.adapter = null
        super.onDestroyView()
    }

    private fun setupCarouselInfrastructure() {
        val header = headerBinding ?: return
        ensureCarouselPaging(header)
        if (header.carousel.adapter == null) {
            header.carousel.adapter = HomeCarouselAdapter()
        }
        val cachedCarousel = appContainerOrNull()?.homeCarouselRepository?.peekCachedItems()
        if (cachedCarousel.isNullOrEmpty() && !isCarouselHeaderVisible()) {
            hideCarousel()
            beginHeaderCarouselLoading()
        }
        ensureCarouselSubscription()
    }

    private fun ensureCarouselSubscription() {
        if (carouselItemsJob?.isActive == true) return
        val repository = appContainerOrNull()?.homeCarouselRepository ?: return
        carouselItemsJob?.cancel()
        carouselItemsJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                repository.carouselItems().collect { items ->
                    if (!canUpdateFeedUi() || headerBinding == null) return@collect
                    if (items.isEmpty()) {
                        // Con el carrusel ya visible, una emisión vacía suele ser un fallo
                        // transitorio de una recarga en segundo plano (ver el `.catch` de
                        // carouselItems()) -- no lo escondemos solo por eso. Pero si de verdad ya
                        // no queda ninguna fuente VOD activa (p. ej. se acaba de desactivar la
                        // última lista con películas), hay que ocultarlo igualmente, aunque
                        // todavía estuviera mostrando el último contenido conocido.
                        if (isCarouselHeaderVisible() && hasMovieSourcesForCarousel()) return@collect
                        hideCarousel()
                    } else {
                        showCarousel(items)
                    }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                return@launch
            } catch (_: Exception) {
                if (isCarouselHeaderVisible()) return@launch
                hideCarousel()
            }
            if (!isActive) return@launch
            if (isCarouselHeaderVisible()) {
                completeHeaderCarouselLoadAttempt()
            } else if (headerCarouselAwaitingContent) {
                if (!hasMovieSourcesForCarousel()) {
                    headerCarouselAwaitingContent = false
                    headerCarouselLoading?.cancel()
                } else {
                    completeHeaderCarouselLoadAttempt()
                }
            }
        }
    }

    private fun showCarousel(items: List<HomeCarouselItem>) {
        if (items.isEmpty()) return
        if (!canUpdateFeedUi()) return
        val signature = carouselSignature(items)
        val alreadyShowing = signature == carouselContentSignature && isCarouselHeaderVisible()
        if (alreadyShowing) {
            headerCarouselAwaitingContent = false
            headerCarouselLoading?.cancel()
            return
        }
        carouselContentSignature = signature
        val header = headerBinding ?: return
        attachHeaderNestedAdapters()
        ensureCarouselPaging(header)
        val adapter = header.carousel.adapter as? HomeCarouselAdapter
        if (adapter != null) {
            adapter.submitItems(items)
        } else {
            header.carousel.adapter = HomeCarouselAdapter(items)
        }
        header.carousel.isVisible = true
        updateHeaderTopSpacer(hasCarousel = true)
        headerCarouselAwaitingContent = false
        headerCarouselLoading?.cancel()
        context?.let { HomeCarouselImageLoader.preload(it, items) }
        startCarouselAutoScroll()
    }

    private fun carouselSignature(items: List<HomeCarouselItem>): String {
        return items.joinToString(separator = "|") { it.stableKey() }
    }

    private fun hideCarousel() {
        if (!canUpdateFeedUi()) return
        val header = headerBinding ?: return
        stopCarouselAutoScroll()
        carouselContentSignature = null
        header.carousel.isVisible = false
        (header.carousel.adapter as? HomeCarouselAdapter)?.submitItems(emptyList())
            ?: run { header.carousel.adapter = HomeCarouselAdapter() }
        updateHeaderTopSpacer(hasCarousel = false)
    }

    private fun updateHeaderTopSpacer(hasCarousel: Boolean) {
        val header = headerBinding ?: return
        header.headerTopSpacer.isVisible = !hasCarousel
    }

    private fun refreshHeaderTopSpacer() {
        val header = headerBinding ?: return
        updateHeaderTopSpacer(hasCarousel = header.carousel.isVisible)
    }

    private fun setupSliderInfrastructure() {
        val header = headerBinding ?: return
        val slider = header.slider
        if (slider.layoutManager == null) {
            slider.layoutManager = horizontalLayoutManager()
        }
        HorizontalRecyclerViewHelper.prepare(slider)
        if (sliderAdapter == null) {
            sliderAdapter = HomeSliderAdapter(onChannelClick = ::playLiveChannel)
        }
        if (slider.adapter !== sliderAdapter) {
            slider.adapter = sliderAdapter
        }
        sliderScrollListener?.let { slider.removeOnScrollListener(it) }
        sliderScrollListener = object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (!canUpdateFeedUi() || dx <= 0) return
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                val total = sliderAdapter?.itemCount ?: 0
                if (total > 0 && lastVisible >= total - HomeLiveRepository.SLIDER_LOAD_MORE_THRESHOLD) {
                    loadMoreLiveChannels()
                }
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    enrichVisibleSliderItems(recyclerView)
                }
            }
        }
        slider.addOnScrollListener(sliderScrollListener!!)
    }

    /** Reanuda carga paginada y EPG tras volver a inicio (p. ej. reproductor abierto al arrancar). */
    private fun resumeLiveSliderOnReturn() {
        if (!canUpdateFeedUi() || headerBinding == null) return
        setupSliderInfrastructure()
        if (sliderAdapter?.hasRealContent() != true) {
            if (homeContentLoadJob?.isActive != true) {
                loadHomeContent()
            }
            return
        }
        headerBinding?.slider?.post {
            headerBinding?.slider?.let { enrichVisibleSliderItems(it) }
        }
    }

    private fun enrichVisibleSliderItems(recyclerView: RecyclerView, layoutRetry: Int = 0, force: Boolean = false) {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) {
            if (layoutRetry < LIVE_SLIDER_LAYOUT_RETRIES &&
                sliderAdapter?.hasRealContent() == true &&
                recyclerView.isAttachedToWindow &&
                recyclerView.isShown
            ) {
                recyclerView.post {
                    enrichVisibleSliderItems(recyclerView, layoutRetry + 1, force)
                }
            }
            return
        }
        enrichLivePageAsync(fromIndex = first, count = last - first + 1, force = force)
    }

    private fun prepareStaticPosterRows() {
        val header = headerBinding ?: return
        preparePosterRow(header.topMovies)
        preparePosterRow(header.topSeries)
        preparePosterRow(header.continueWatching)
        preparePosterRow(header.myList)
        preparePosterRow(header.newReleases)
        preparePosterRow(header.newReleasesSeries)
    }

    private fun resetLiveChannelPagination() {
        liveChannelOffset = 0
        liveChannelLoading = false
        liveChannelExhausted = false
        liveChannelEntries.clear()
        // Invalida cualquier carga/enriquecimiento en vuelo de la combinación de playlists
        // anterior: sin esto, una respuesta tardía podía escribir el canal de la lista vieja
        // en una posición que el slider ya había reasignado a otro canal (incluido el caso de
        // nombres duplicados entre listas).
        liveSliderGeneration++
    }

    private fun loadMoreLiveChannels() {
        if (!canUpdateFeedUi() || liveChannelLoading || liveChannelExhausted) return
        liveChannelLoading = true
        val liveRepository = appContainerOrNull()?.homeLiveRepository ?: run {
            liveChannelLoading = false
            return
        }
        val offset = liveChannelOffset
        val generation = liveSliderGeneration
        viewLifecycleOwner.lifecycleScope.launch {
            val page = runCatching {
                liveRepository.loadPageStable(
                    offset = offset,
                    limit = HomeLiveRepository.SLIDER_PAGE_SIZE
                )
            }.getOrDefault(HomeLiveRepository.HomeLivePage(emptyList(), emptyList()))
            if (!canUpdateFeedUi() || headerBinding == null || generation != liveSliderGeneration) return@launch
            if (page.items.isNotEmpty()) {
                liveChannelEntries.addAll(page.entries)
                sliderAdapter?.appendItems(page.items)
                liveChannelOffset += page.items.size
                headerBinding?.slider?.post {
                    headerBinding?.slider?.let { enrichVisibleSliderItems(it) }
                }
            }
            if (page.items.size < HomeLiveRepository.SLIDER_PAGE_SIZE) {
                liveChannelExhausted = true
            }
            liveChannelLoading = false
        }
    }

    private fun enrichLivePageAsync(fromIndex: Int, count: Int, force: Boolean = false) {
        if (count <= 0 || !canUpdateFeedUi()) return
        val liveRepository = appContainerOrNull()?.homeLiveRepository ?: return
        val endIndex = minOf(fromIndex + count, liveChannelEntries.size)
        if (fromIndex >= endIndex) return

        val pendingIndices = (fromIndex until endIndex).filter { index ->
            force || sliderAdapter?.itemAt(index)?.epgLoaded != true
        }
        if (pendingIndices.isEmpty()) return

        val generation = liveSliderGeneration
        val entriesToEnrich = pendingIndices.map { liveChannelEntries[it] }
        val expectedChannelIds = entriesToEnrich.map { ChannelKeyResolver.compositeKey(it.playlistId, it.item) }
        viewLifecycleOwner.lifecycleScope.launch {
            val enriched = runCatching {
                liveRepository.enrichEntries(entriesToEnrich)
            }.getOrDefault(emptyList())
            if (!canUpdateFeedUi() || headerBinding == null || enriched.isEmpty() ||
                generation != liveSliderGeneration
            ) {
                return@launch
            }
            pendingIndices.forEachIndexed { enrichIndex, adapterIndex ->
                val item = enriched.getOrNull(enrichIndex) ?: return@forEachIndexed
                // La posición pudo haber sido reasignada a otro canal mientras el enriquecimiento
                // estaba en curso (p. ej. paginación adicional insertada por delante). Solo se
                // escribe si el canal que ocupa hoy esa posición sigue siendo, por id, el mismo
                // que se pidió enriquecer — nunca se compara por nombre.
                val currentChannelId = sliderAdapter?.itemAt(adapterIndex)?.channelId
                if (currentChannelId != expectedChannelIds.getOrNull(enrichIndex)) return@forEachIndexed
                sliderAdapter?.updateItems(listOf(item), adapterIndex)
            }
        }
    }

    private fun playLiveChannel(item: HomeSliderItem) {
        if (item.isPlaceholder) return
        val url = item.streamUrl?.trim().orEmpty()
        if (url.isBlank()) {
            Toast.makeText(requireContext(), R.string.tv_playback_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        // Diagnóstico temporal (canal equivocado al abrir desde el slider): qué se pulsó
        // exactamente, para comparar contra lo que PlayerActivity recibe y resuelve.
        TramaLog.d(TAG, "Slider click: title=\"${item.title}\" channelId=${item.channelId} url=$url")
        val channel = PlayerChannelItem.fromHomeSlider(item) ?: return
        // Sin sembrar más de un canal, el reproductor arrancaba con zapScope ALL_CHANNELS pero una
        // lista de un solo elemento: onZapChannel() se aborta si channels.size <= 1, así que
        // siguiente/anterior no hacía nada hasta que loadAllZapChannels() terminaba de recorrer
        // TODO el catálogo (varios segundos la primera vez, con playlists grandes). Sembrando aquí
        // los canales que ya están en memoria (esta fila del slider) el zapeo funciona desde el
        // primer fotograma; loadAllZapChannels() sigue sustituyendo esta lista por el catálogo
        // completo en segundo plano igual que antes (mismo patrón ya aplicado en TvHomeFragment).
        val seedChannels = sliderAdapter?.currentItems().orEmpty().mapNotNull { PlayerChannelItem.fromHomeSlider(it) }
        PlaybackLauncher.launchLive(
            context = requireActivity(),
            url = url,
            title = channel.title,
            channel = channel
        ) {
            PlayerIntent.fromChannel(
                context = requireContext(),
                channel = channel,
                channels = seedChannels,
                isLive = true,
                zapScope = ZapChannelScope.ALL_CHANNELS
            )
        }
    }

    private fun bindLiveSlider(items: List<HomeSliderItem>) {
        if (!canUpdateFeedUi()) return
        val header = headerBinding ?: return
        // [SLIDER-DIAG] Este es el punto real de "reconstrucción" visible: submitItems() hace
        // notifyDataSetChanged() sobre TODO el RecyclerView (pierde posición de scroll y repinta
        // cada fila). Si este log aparece más de una vez sin que el usuario haya cambiado de
        // playlist/categoría/día, aquí está el origen del bug 2.
        TramaLog.d(TAG, "[SLIDER-DIAG] bindLiveSlider: submitItems con ${items.size} elementos")
        if (sliderAdapter == null) {
            sliderAdapter = HomeSliderAdapter(onChannelClick = ::playLiveChannel)
        }
        attachHeaderNestedAdapters()
        sliderAdapter?.submitItems(items)
        val hasContent = items.any { !it.isPlaceholder }
        if (hasContent) {
            liveSliderStale = false
        }
        updateLiveSectionVisibility(hasContent)
        hideSliderLoading()
        requestNestedRowLayout(header.slider)
    }

    private fun bindTopTmdbContent(content: HomeTmdbContent?) {
        if (!canUpdateFeedUi()) return
        val header = headerBinding ?: return
        if (content == null || !content.enabled) {
            hideTopTmdbSections(header)
            return
        }
        bindTopTmdbRow(
            headerView = header.topMoviesHeader,
            recyclerView = header.topMovies,
            items = content.topMovies
        )
        bindTopTmdbRow(
            headerView = header.topSeriesHeader,
            recyclerView = header.topSeries,
            items = content.topSeries
        )
        refreshNestedPosterRows(header)
    }

    private fun hideTopTmdbSections(header: ItemHomeFeedHeaderBinding) {
        header.topMoviesHeader.isVisible = false
        header.topMovies.isVisible = false
        header.topSeriesHeader.isVisible = false
        header.topSeries.isVisible = false
        refreshNestedPosterRows(header)
    }

    private fun bindTopTmdbRow(
        headerView: View,
        recyclerView: RecyclerView,
        items: List<HomePosterItem>
    ) {
        if (items.isEmpty()) {
            headerView.isVisible = false
            recyclerView.isVisible = false
            return
        }
        headerView.isVisible = true
        recyclerView.isVisible = true
        bindPosterRow(recyclerView, items)
    }

    private fun bindPreview(preview: HomeCatalogPreview) {
        if (!canUpdateFeedUi()) return
        val header = headerBinding ?: return
        bindNovedadesRow(
            titleView = header.newReleasesTitle,
            recyclerView = header.newReleases,
            items = preview.newMovies,
            kind = CatalogKind.MOVIES,
            categoryName = getString(R.string.home_new_movies)
        )
        bindNovedadesRow(
            titleView = header.newReleasesSeriesTitle,
            recyclerView = header.newReleasesSeries,
            items = preview.newSeries,
            kind = CatalogKind.SERIES,
            categoryName = getString(R.string.home_new_series)
        )
        bindPersonalRow(
            titleView = header.continueWatchingTitle,
            recyclerView = header.continueWatching,
            items = preview.continueWatching,
            categoryId = CatalogConstants.PLACEHOLDER_CONTINUE,
            categoryName = getString(R.string.home_continue_watching)
        )
        bindPersonalRow(
            titleView = header.myListTitle,
            recyclerView = header.myList,
            items = preview.myList,
            categoryId = CatalogConstants.PLACEHOLDER_MY_LIST,
            categoryName = getString(R.string.home_my_list)
        )
        refreshNestedPosterRows(header)
    }

    private fun bindCategorySections(sections: List<com.trama.trama.ui.home.model.HomeCatalogSection>) {
        if (!canUpdateFeedUi()) return
        runOnFeedListWhenLayoutSafe {
            categoryRowsAdapter?.submitSections(sections)
        }
    }

    private fun appendCategorySections(sections: List<com.trama.trama.ui.home.model.HomeCatalogSection>) {
        if (sections.isEmpty() || !canUpdateFeedUi()) return
        runOnFeedListWhenLayoutSafe {
            val adapter = categoryRowsAdapter ?: return@runOnFeedListWhenLayoutSafe
            if (adapter.itemCount == 0) {
                adapter.submitSections(sections)
            } else {
                adapter.appendSections(sections)
            }
        }
    }

    private fun bindPersonalRow(
        titleView: View,
        recyclerView: RecyclerView,
        items: List<HomePosterItem>,
        categoryId: String,
        categoryName: String
    ) {
        if (items.isEmpty()) {
            titleView.isVisible = false
            recyclerView.isVisible = false
            return
        }
        titleView.isVisible = true
        recyclerView.isVisible = true
        bindCatalogPosterRow(recyclerView, items, CatalogKind.MOVIES, categoryId, categoryName)
    }

    private fun bindNovedadesRow(
        titleView: View,
        recyclerView: RecyclerView,
        items: List<HomePosterItem>,
        kind: CatalogKind,
        categoryName: String
    ) {
        if (items.isEmpty()) {
            titleView.isVisible = false
            recyclerView.isVisible = false
            return
        }
        titleView.isVisible = true
        recyclerView.isVisible = true
        bindCatalogPosterRow(recyclerView, items, kind, CatalogConstants.CATEGORY_NOVEDADES, categoryName)
    }

    private fun bindCatalogPosterRow(
        recyclerView: RecyclerView,
        items: List<HomePosterItem>,
        kind: CatalogKind,
        categoryId: String,
        categoryName: String
    ) {
        val watchHistoryRepository = appContainerOrNull()?.watchHistoryRepository
        val rowItems = HomePosterMapper.withMoreTile(items, kind, categoryId, categoryName)
        val adapter = recyclerView.adapter as? HomePosterAdapter
        if (adapter != null) {
            adapter.submitItems(rowItems)
            adapter.refreshProgressBars()
        } else {
            recyclerView.adapter = HomePosterAdapter(rowItems, watchHistoryRepository)
        }
    }

    private fun preparePosterRow(recyclerView: RecyclerView) {
        recyclerView.layoutManager = horizontalLayoutManager()
        recyclerView.setRecycledViewPool(CategoryRowSharedPool.forContext(recyclerView.context))
        HorizontalRecyclerViewHelper.prepare(recyclerView)
        recyclerView.adapter = HomePosterAdapter(
            watchHistoryRepository = appContainerOrNull()?.watchHistoryRepository
        )
    }

    private fun bindPosterRow(recyclerView: RecyclerView, items: List<HomePosterItem>) {
        if (recyclerView.layoutManager == null) {
            preparePosterRow(recyclerView)
        }
        val watchHistoryRepository = appContainerOrNull()?.watchHistoryRepository
        val adapter = recyclerView.adapter as? HomePosterAdapter
        if (adapter != null) {
            adapter.submitItems(items)
        } else {
            recyclerView.adapter = HomePosterAdapter(items, watchHistoryRepository)
        }
    }

    private fun horizontalLayoutManager() = LinearLayoutManager(
        requireContext(),
        LinearLayoutManager.HORIZONTAL,
        false
    )

    private fun startCarouselAutoScroll() {
        stopCarouselAutoScroll()
        carouselScrollRunnable = object : Runnable {
            override fun run() {
                if (!canUpdateFeedUi()) return
                val header = headerBinding ?: return
                val layoutManager = header.carousel.layoutManager as? LinearLayoutManager ?: return
                val currentPosition = layoutManager.findFirstVisibleItemPosition()
                val itemCount = header.carousel.adapter?.itemCount ?: 0
                if (itemCount == 0) return

                val nextPosition = if (currentPosition + 1 >= itemCount) 0 else currentPosition + 1
                header.carousel.smoothScrollToPosition(nextPosition)
                handler.postDelayed(this, CAROUSEL_INTERVAL_MS)
            }
        }
        handler.postDelayed(carouselScrollRunnable!!, CAROUSEL_INTERVAL_MS)
    }

    private fun stopCarouselAutoScroll() {
        carouselScrollRunnable?.let { handler.removeCallbacks(it) }
        carouselScrollRunnable = null
    }

    companion object {
        private const val TAG = "HomeFragment"
        /** El degradado de la cabecera sale esta distancia antes de que el carrusel termine de salir. */
        private const val TOP_BAR_SCRIM_LEAD_DP = 140
        private const val CAROUSEL_INTERVAL_MS = 5_000L
        private const val HOME_INVALIDATION_DEBOUNCE_MS = 150L
        private const val LIVE_SLIDER_LAYOUT_RETRIES = 4
        private const val EPG_REVISION_DEBOUNCE_MS = 2_000L
    }
}
