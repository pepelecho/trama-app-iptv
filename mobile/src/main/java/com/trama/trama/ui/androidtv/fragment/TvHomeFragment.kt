package com.trama.trama.ui.androidtv.fragment

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.repository.HomeCatalogRepository
import com.trama.trama.data.repository.HomeLiveRepository
import com.trama.trama.data.repository.HomeTmdbContent
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.databinding.FragmentTvHomeBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.adapter.TvHomeSection
import com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter
import com.trama.trama.ui.androidtv.catalog.TvCatalogDetailsIntent
import com.trama.trama.ui.androidtv.decoration.TvHomeRowSpacingDecoration
import com.trama.trama.ui.androidtv.viewholder.TvHeroViewHolder
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.model.HomeCarouselItem
import com.trama.trama.ui.home.model.HomeCatalogPreview
import com.trama.trama.ui.home.model.HomeCatalogSection
import com.trama.trama.ui.home.model.HomePosterItem
import com.trama.trama.ui.home.model.HomeSliderItem
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home de Android TV: Hero cinematográfico + filas horizontales, con el mismo contenido que la
 * Home móvil ([com.trama.trama.ui.fragments.HomeFragment]) — slider de canales en vivo, Top
 * TMDB, recién añadidos, continuar viendo, mi lista y categorías paginadas — todo servido por
 * los mismos Repository ya existentes, sin ninguna carga ni llamada de red nueva.
 */
class TvHomeFragment :
    BaseFragment<FragmentTvHomeBinding>(FragmentTvHomeBinding::inflate),
    BackNavigationConsumer {

    private var sectionAdapter: TvHomeSectionAdapter? = null

    private val autoplayHandler = Handler(Looper.getMainLooper())
    private val autoplayRunnable = Runnable {
        sectionAdapter?.advanceHero()
        scheduleAutoplay()
    }

    private var isNearFeedBottom = false
    private var categorySectionsLoading = false
    private var categoryPrefetchJob: Job? = null
    private var categoryScrollLoadJob: Job? = null
    /** Suscripción en curso al hero ([subscribeHero]); se renueva con cada cambio de catálogo. */
    private var heroJob: Job? = null
    /** Carga en curso de las filas ([loadFixedRows]); se cancela si llega otra recarga. */
    private var fixedRowsJob: Job? = null
    /** Última revisión del catálogo ya reflejada en pantalla (ver [observeCatalogInvalidation]). */
    private var lastHandledCatalogRevision = 0L
    private var scrollListenerAttached = false
    private var personalRowsObserversStarted = false
    /** Evita rebind de filas personales antes del primer applyFixedRows con datos reales. */
    private var fixedRowsReady = false

    /** Último estado de filas fijas (para reaplicar Seguir viendo / Mi lista sin perder categorías).
     * Acumula TODAS las páginas ya cargadas de canales (no solo la primera), tanto para volver a
     * sembrar el zapeo ([playLiveChannel]) como para que [rebindFixedRowsPreservingCategories] no
     * pierda páginas ya cargadas al reconstruir la fila. */
    private var lastChannelItems: List<HomeSliderItem> = emptyList()
    /** Mismas entradas crudas que [lastChannelItems], acumuladas en paralelo -- necesarias para
     *  volver a pedir el EPG de los canales ya pintados cuando llega tarde (ver
     *  [observeEpgReadiness]/[refreshChannelEpg]). */
    private var lastLiveEntries: List<TvGuideChannelEntry> = emptyList()
    private var lastTmdb: HomeTmdbContent? = null
    private var epgRevisionObserverStarted = false

    // ---- Paginación de la fila de canales en vivo (igual que HomeFragment móvil) ----
    private var liveChannelOffset = 0
    private var liveChannelLoading = false
    private var liveChannelExhausted = false
    /** Invalida respuestas en vuelo de una carga anterior (ver [loadFixedRows]/
     *  [loadMoreLiveChannels]): sin esto, un enriquecido EPG de la carga anterior podía escribir
     *  en [lastChannelItems] después de que ya hubiera una lista nueva (p. ej. tras tocar listas),
     *  pegando la cola vieja detrás de la nueva -- mismo patrón que ya usa
     *  [com.trama.trama.ui.fragments.HomeFragment] en móvil (`liveSliderGeneration`). */
    private var liveSliderGeneration = 0

    override fun initComponents() = Unit

    override fun initUi() {
        val adapter = TvHomeSectionAdapter(
            onPlayClick = ::openCarouselDetails,
            onChannelClick = ::playLiveChannel,
            onNavigateToTop = ::returnFocusToHero,
            onNavigateToMenu = ::focusMenu,
            onHeroAdvanced = {
                scheduleAutoplay()
                returnFocusToHero()
            },
            onLoadMoreChannels = ::onChannelRowNearEnd
        )
        sectionAdapter = adapter

        binding.rvHome.layoutManager = LinearLayoutManager(requireContext())
        binding.rvHome.adapter = adapter
        binding.rvHome.addItemDecoration(
            TvHomeRowSpacingDecoration(resources.getDimensionPixelSize(R.dimen.tv_home_row_spacing))
        )

        PerfTrace.mark("TV_HOME_INIT_UI") // INSTRUMENTACIÓN TEMPORAL
        lastHandledCatalogRevision = TramaApplication.from(requireContext()).container
            .playlistCatalogInvalidator.currentRevision()
        loadHero()
        loadFixedRows()
        observePersonalRowChanges()
        observeEpgReadiness()
        observeCatalogInvalidation()
    }

    /**
     * El catálogo ha cambiado (lista añadida/actualizada/eliminada, o una PRIMERA importación que
     * va publicando su contenido por fases): se recargan las filas, como hace Inicio en móvil.
     * Antes esta pantalla no escuchaba la señal: una lista recién importada no aparecía aquí hasta
     * que el fragment se recreaba. El hero también hay que volver a pedirlo ([subscribeHero]).
     */
    private fun observeCatalogInvalidation() {
        val invalidator = TramaApplication.from(requireContext()).container.playlistCatalogInvalidator
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                invalidator.revision.collect { revision ->
                    if (revision <= lastHandledCatalogRevision) return@collect
                    lastHandledCatalogRevision = revision
                    categoryPrefetchJob?.cancel()
                    categoryScrollLoadJob?.cancel()
                    categorySectionsLoading = false
                    subscribeHero()
                    loadFixedRows()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Igual que Home móvil: refrescar progreso / mi lista y re-enlazar las filas personales.
        refreshPersonalRows()
    }

    private fun openCarouselDetails(item: HomeCarouselItem) {
        TvCatalogDetailsIntent.create(requireContext(), item)?.let(::startActivity)
    }

    private fun playLiveChannel(item: HomeSliderItem) {
        if (item.isPlaceholder) return
        val url = item.streamUrl?.trim().orEmpty()
        if (url.isBlank()) {
            Toast.makeText(requireContext(), R.string.tv_playback_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val channel = PlayerChannelItem.fromHomeSlider(item) ?: return
        // TvChannelsFragment todavía es un placeholder, así que este slider es la única puerta
        // de entrada a los canales en TV: sin sembrar más de un canal, el reproductor arrancaba
        // con zapScope ALL_CHANNELS pero una lista de un solo elemento, y next/prev no hacía nada
        // hasta que loadAllZapChannels() terminaba de recorrer TODO el catálogo (varios segundos
        // la primera vez que arranca la app). Sembrando aquí los canales que ya están en memoria
        // (esta fila del slider) el zapeo funciona desde el primer fotograma; loadAllZapChannels()
        // sigue sustituyendo esta lista por el catálogo completo en segundo plano igual que antes.
        val seedChannels = lastChannelItems.mapNotNull { PlayerChannelItem.fromHomeSlider(it) }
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
                zapScope = ZapChannelScope.ALL_CHANNELS
            )
        }
    }

    /** Vuelve al Hero (posición 0): D-pad UP desde la primera fila sin nada focusable encima, o
     * BACK mientras el usuario está desplazado dentro de las filas. Reintenta unas pocas veces
     * porque, tras un salto de scroll grande, el ViewHolder de la posición 0 puede tardar más de
     * un frame en quedar disponible. */
    private fun returnFocusToHero(attemptsLeft: Int = 5) {
        binding.rvHome.scrollToPosition(0)
        binding.rvHome.post {
            val hero = binding.rvHome.findViewHolderForAdapterPosition(0) as? TvHeroViewHolder
            if (hero != null) {
                hero.focusHero()
            } else if (attemptsLeft > 0) {
                returnFocusToHero(attemptsLeft - 1)
            }
        }
    }

    private fun focusMenu() {
        (activity as? TvMainActivity)?.focusRailMenu()
    }

    // ---- Hero ----

    private fun loadHero() {
        val repository = TramaApplication.from(requireContext()).container.homeCarouselRepository
        (activity as? TvMainActivity)?.setHomeHeroEmpty(false)
        repository.peekCachedItems()?.let { sectionAdapter?.submitHero(it) }
        subscribeHero()
        scheduleAutoplay()
    }

    /**
     * `carouselItems()` NO es un flujo vivo: emite lo que haya (caché y/o un cálculo) y termina.
     * Por eso hay que volver a suscribirse cuando cambia el catálogo (ver
     * [observeCatalogInvalidation]), igual que hace Inicio en móvil. Sin ello, tras restaurar un
     * backup la única pasada se hacía con el catálogo aún vacío, emitía "nada" y el hero se quedaba
     * sin cargar hasta reiniciar la app, aunque las películas llegaran segundos después.
     */
    private fun subscribeHero() {
        val repository = TramaApplication.from(requireContext()).container.homeCarouselRepository
        heroJob?.cancel()
        heroJob = viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.carouselItems().collect { items ->
                    sectionAdapter?.submitHero(items)
                    // Sin slider (p. ej. tras restaurar un backup, con el catalogo aun vacio) no
                    // hay logo de hero: el logo de marca se queda recortado en vez de completo.
                    // La marca es "pegajosa" para este Inicio: si el hero aparece despues, el
                    // logo solo se abre si esta realmente a la vista, no por "se esperaba hero".
                    if (items.isEmpty()) (activity as? TvMainActivity)?.setHomeHeroEmpty(true)
                }
            }
        }
    }

    private fun scheduleAutoplay() {
        autoplayHandler.removeCallbacks(autoplayRunnable)
        autoplayHandler.postDelayed(autoplayRunnable, HERO_AUTOPLAY_INTERVAL_MS)
    }

    // ---- Filas fijas: slider de canales + Top TMDB + recién añadidos + continuar viendo + mi lista ----

    private fun loadFixedRows() {
        val container = TramaApplication.from(requireContext()).container
        val liveRepository = container.homeLiveRepository
        val tmdbRepository = container.homeTmdbRepository
        val catalogRepository = container.homeCatalogRepository

        val cachedTmdb = tmdbRepository.peekCached()
        val cachedPreview = catalogRepository.peekPreview()
        if (cachedTmdb != null || cachedPreview != null) {
            sectionAdapter?.submitSections(
                applyFixedRows(channelItems = emptyList(), tmdb = cachedTmdb, preview = cachedPreview)
            )
        }

        liveChannelOffset = 0
        liveChannelLoading = false
        liveChannelExhausted = false
        lastLiveEntries = emptyList()
        val generation = ++liveSliderGeneration

        fixedRowsJob?.cancel()
        fixedRowsJob = viewLifecycleOwner.lifecycleScope.launch {
            val livePage = coroutineScope {
                val liveDeferred = async {
                    runCatching {
                        liveRepository.loadFirstPageFast(limit = HomeLiveRepository.SLIDER_PAGE_SIZE)
                    }.getOrNull()
                }
                val tmdbDeferred = async {
                    runCatching { tmdbRepository.loadTopContent() }.getOrNull()
                }
                // Siempre loadPreview(): aunque haya caché, refresca Seguir viendo / Mi lista
                // (misma semántica que Home móvil).
                val previewDeferred = async {
                    runCatching { catalogRepository.loadPreview() }.getOrNull() ?: cachedPreview
                }

                val page = liveDeferred.await()
                val tmdb = tmdbDeferred.await() ?: cachedTmdb
                val preview = previewDeferred.await() ?: cachedPreview
                sectionAdapter?.submitSections(applyFixedRows(page?.items.orEmpty(), tmdb, preview))
                liveChannelOffset = page?.items?.size ?: 0
                liveChannelExhausted =
                    (page?.items?.size ?: 0) < HomeLiveRepository.SLIDER_PAGE_SIZE
                page
            }

            val entriesToEnrich = livePage?.entries.orEmpty()
            lastLiveEntries = entriesToEnrich
            if (entriesToEnrich.isNotEmpty()) {
                launch {
                    val enriched = runCatching {
                        liveRepository.enrichEntries(entriesToEnrich)
                    }.getOrDefault(livePage?.items.orEmpty())
                    if (!isAdded || enriched.isEmpty() || generation != liveSliderGeneration) return@launch
                    lastChannelItems = if (lastChannelItems.size > enriched.size) {
                        enriched + lastChannelItems.drop(enriched.size)
                    } else {
                        enriched
                    }
                    sectionAdapter?.updateChannelPrefix(enriched)
                }
            }

            loadCategorySections(catalogRepository)
            setupCategoryScrollListener()
        }
    }

    /** Al llegar a la última tarjeta cargada y pulsar D-pad DERECHA
     * ([com.trama.trama.ui.androidtv.navigation.TvDpadNavigation.handleHorizontalRowKey]): si aún
     * quedan canales por cargar, dispara la carga y devuelve true para que esa navegación NO haga
     * wrap-around a la primera tarjeta mientras la página siguiente llega. Si ya está agotada la
     * lista, devuelve false y el wrap-around de siempre vuelve a aplicar. */
    private fun onChannelRowNearEnd(): Boolean {
        if (liveChannelExhausted) return false
        loadMoreLiveChannels()
        return true
    }

    /** Al acercarse al final de la fila de canales en vivo (ver
     * [TvChannelSliderRowViewHolder][com.trama.trama.ui.androidtv.viewholder.TvChannelSliderRowViewHolder]):
     * carga la siguiente página igual que [com.trama.trama.ui.fragments.HomeFragment] en móvil --
     * las tarjetas se añaden en cuanto llega la página (sin EPG todavía), y el enriquecido EPG va
     * aparte, sin bloquear su aparición. Antes esperaba a tener también el EPG antes de añadir
     * nada, así que con D-pad (bloqueado en la última tarjeta mientras carga, ver
     * [onChannelRowNearEnd]) el avance se notaba parado más tiempo del necesario. */
    private fun loadMoreLiveChannels() {
        if (!isAdded || liveChannelLoading || liveChannelExhausted) return
        liveChannelLoading = true
        val liveRepository = TramaApplication.from(requireContext()).container.homeLiveRepository
        val offset = liveChannelOffset
        val generation = liveSliderGeneration
        viewLifecycleOwner.lifecycleScope.launch {
            val page = runCatching {
                liveRepository.loadPageStable(offset = offset, limit = HomeLiveRepository.SLIDER_PAGE_SIZE)
            }.getOrNull()
            if (!isAdded || sectionAdapter == null || generation != liveSliderGeneration) return@launch
            val insertStart = lastChannelItems.size
            if (!page?.items.isNullOrEmpty()) {
                lastChannelItems = lastChannelItems + page!!.items
                liveChannelOffset += page.items.size
                sectionAdapter?.appendChannelItems(page.items)
            }
            if ((page?.items?.size ?: 0) < HomeLiveRepository.SLIDER_PAGE_SIZE) {
                liveChannelExhausted = true
            }
            liveChannelLoading = false

            val entries = page?.entries.orEmpty()
            if (entries.isNotEmpty()) {
                lastLiveEntries = lastLiveEntries + entries
                launch {
                    val enriched = runCatching {
                        liveRepository.enrichEntries(entries)
                    }.getOrDefault(emptyList())
                    if (!isAdded || enriched.isEmpty() || generation != liveSliderGeneration) return@launch
                    if (insertStart < lastChannelItems.size) {
                        lastChannelItems = lastChannelItems.toMutableList().also { list ->
                            enriched.forEachIndexed { i, item ->
                                val pos = insertStart + i
                                if (pos < list.size) list[pos] = item
                            }
                        }
                    }
                    sectionAdapter?.updateChannelRange(insertStart, enriched)
                }
            }
        }
    }

    /**
     * El enriquecido inicial de una página ([loadFixedRows]/[loadMoreLiveChannels]) pide el EPG
     * con la revisión que hubiera publicada EN ESE MOMENTO -- si la fuente EPG de la playlist
     * todavía se está descargando/indexando (import completo: parseo + volcado a Room, que puede
     * tardar bastantes segundos, ver [com.trama.trama.data.repository.EpgUpdateCoordinator]), esa
     * primera resolución no encuentra nada y la tarjeta se queda mostrando solo el nombre del
     * canal -- Y AHÍ SE QUEDABA para siempre, porque nada volvía a pedirlo. Aquí se observa la
     * señal "EPG lista" ([com.trama.trama.data.repository.TvEpgService.indexRevisions], que solo
     * se publica cuando el matching proactivo completo ya terminó) y, si cambia después de la
     * carga inicial, se repite el enriquecido de los canales ya pintados.
     */
    private fun observeEpgReadiness() {
        if (epgRevisionObserverStarted) return
        epgRevisionObserverStarted = true
        val tvEpgService = TramaApplication.from(requireContext()).container.tvEpgService
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var baseline: Long? = null
                tvEpgService.indexRevisions.collect { revision ->
                    val previous = baseline
                    baseline = revision
                    // La primera emisión de un StateFlow es el valor YA vigente al suscribirse, no
                    // un cambio real -- tratarla como disparador repetiría el enriquecido cada vez
                    // que se reentra a Inicio aunque la EPG no haya cambiado desde la última vez.
                    if (previous != null) refreshChannelEpg()
                }
            }
        }
    }

    private fun refreshChannelEpg() {
        val entries = lastLiveEntries
        if (entries.isEmpty()) return
        val liveRepository = TramaApplication.from(requireContext()).container.homeLiveRepository
        val generation = liveSliderGeneration
        viewLifecycleOwner.lifecycleScope.launch {
            val enriched = runCatching { liveRepository.enrichEntries(entries) }.getOrNull()
            if (!isAdded || enriched.isNullOrEmpty() || generation != liveSliderGeneration) return@launch
            lastChannelItems = enriched
            sectionAdapter?.updateChannelPrefix(enriched)
        }
    }

    /**
     * Observa cambios de Mi lista e historial como [com.trama.trama.ui.fragments.HomeFragment],
     * para que Seguir viendo / Mi lista aparezcan y se actualicen en caliente.
     */
    private fun observePersonalRowChanges() {
        if (personalRowsObserversStarted) return
        personalRowsObserversStarted = true
        val container = TramaApplication.from(requireContext()).container
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    container.myListRepository.changes().collect {
                        refreshPersonalRows()
                    }
                }
                launch {
                    container.watchHistoryRepository.changes().collect {
                        refreshPersonalRows()
                    }
                }
            }
        }
    }

    private fun refreshPersonalRows() {
        val catalogRepository = TramaApplication.from(requireContext()).container.homeCatalogRepository
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                catalogRepository.refreshPlaybackProgressCache()
                catalogRepository.refreshMyListPreview()
                // Si aún no había preview (primera visita sin caché), créalo.
                if (catalogRepository.peekPreview() == null) {
                    runCatching { catalogRepository.loadPreview() }
                }
            }
            if (!isAdded || sectionAdapter == null || !fixedRowsReady) return@launch
            rebindFixedRowsPreservingCategories(catalogRepository)
        }
    }

    private fun rebindFixedRowsPreservingCategories(catalogRepository: HomeCatalogRepository) {
        val preview = catalogRepository.peekPreview()
        val categoryRows = catalogRepository.peekSections().orEmpty().map { it.toTvPosterRow() }
        val fixedRows = applyFixedRows(lastChannelItems, lastTmdb, preview)
        // Un único submitSections con filas fijas + categorías: el DiffUtil de
        // TvHomeSectionAdapter ve la lista completa de una vez y calcula los cambios reales, en
        // vez de reemplazar las filas fijas (submitSections) y luego volver a añadir TODAS las
        // categorías ya visibles como si fueran nuevas (appendSections, sin deduplicar) — eso
        // duplicaba las filas de categoría en cada cambio de Mi lista/historial.
        sectionAdapter?.submitSections(fixedRows + categoryRows)
    }

    private fun applyFixedRows(
        channelItems: List<HomeSliderItem>,
        tmdb: HomeTmdbContent?,
        preview: HomeCatalogPreview?
    ): List<TvHomeSection> {
        lastChannelItems = channelItems
        lastTmdb = tmdb
        fixedRowsReady = true
        val rows = buildList {
            if (channelItems.isNotEmpty()) {
                add(TvHomeSection.ChannelSliderRow(channelItems))
            }
            // TMDB tops: sin portada "Más", igual que móvil.
            if (tmdb?.enabled == true) {
                if (tmdb.topMovies.isNotEmpty()) {
                    add(
                        TvHomeSection.PosterRow(
                            title = getString(R.string.home_top_movies),
                            items = tmdb.topMovies,
                            showTmdbLogo = true
                        )
                    )
                }
                if (tmdb.topSeries.isNotEmpty()) {
                    add(
                        TvHomeSection.PosterRow(
                            title = getString(R.string.home_top_series),
                            items = tmdb.topSeries,
                            showTmdbLogo = true
                        )
                    )
                }
            }
            // Orden idéntico a Home móvil: Seguir viendo → Mi lista → Novedades.
            preview?.let {
                addPosterRowWithMore(
                    title = getString(R.string.home_continue_watching),
                    items = it.continueWatching,
                    kind = CatalogKind.MOVIES,
                    categoryId = CatalogConstants.PLACEHOLDER_CONTINUE
                )?.let(::add)
                addPosterRowWithMore(
                    title = getString(R.string.home_my_list),
                    items = it.myList,
                    kind = CatalogKind.MOVIES,
                    categoryId = CatalogConstants.PLACEHOLDER_MY_LIST
                )?.let(::add)
                addPosterRowWithMore(
                    title = getString(R.string.home_new_movies),
                    items = it.newMovies,
                    kind = CatalogKind.MOVIES,
                    categoryId = CatalogConstants.CATEGORY_NOVEDADES
                )?.let(::add)
                addPosterRowWithMore(
                    title = getString(R.string.home_new_series),
                    items = it.newSeries,
                    kind = CatalogKind.SERIES,
                    categoryId = CatalogConstants.CATEGORY_NOVEDADES
                )?.let(::add)
            }
        }
        return rows
    }

    private fun addPosterRowWithMore(
        title: String,
        items: List<HomePosterItem>,
        kind: CatalogKind,
        categoryId: String,
        playlistId: Long? = null
    ): TvHomeSection.PosterRow? {
        if (items.isEmpty()) return null
        return TvHomeSection.PosterRow(
            title = title,
            items = HomePosterMapper.withMoreTile(items, kind, categoryId, title, playlistId)
        )
    }

    private fun HomeCatalogSection.toTvPosterRow(): TvHomeSection.PosterRow =
        TvHomeSection.PosterRow(
            title = title,
            items = HomePosterMapper.withMoreTile(items, kind, categoryId, title, playlistId)
        )

    // ---- Categorías dinámicas, paginadas (igual que HomeFragment móvil) ----

    private suspend fun loadCategorySections(repository: HomeCatalogRepository) {
        val cached = repository.peekSections()
        val sections = when {
            cached != null && repository.isSectionsFullyLoaded() -> cached
            else -> runCatching { repository.loadInitialCategorySections() }.getOrDefault(emptyList())
        }
        if (sections.isNotEmpty()) {
            sectionAdapter?.appendSections(sections.map { it.toTvPosterRow() })
        }
        if (repository.hasMoreSections()) {
            prefetchCategoryBatches(repository)
        }
    }

    private fun prefetchCategoryBatches(repository: HomeCatalogRepository) {
        // `loadCategorySections()` (única llamadora) es una función suspend que reanuda tras
        // `repository.loadInitialCategorySections()` -- si la vista se destruyó mientras esa
        // llamada estaba en curso, la cancelación cooperativa de la corrutina no llega a
        // detenerla a tiempo (más aún si algún `runCatching` de la cadena se tragó la
        // `CancellationException` en vez de relanzarla), así que este código puede seguir
        // ejecutándose con la vista ya destruida. `viewLifecycleOwner` lanza
        // `IllegalStateException` en ese caso exacto ("before onCreateView() or after
        // onDestroyView()") -- crash real confirmado en dispositivo. `isAdded` NO basta de guarda
        // aquí (puede seguir siendo true con la vista ya destruida); hace falta comprobar `view`.
        if (view == null) return
        if (!repository.hasMoreSections()) return
        categoryPrefetchJob?.cancel()
        categoryPrefetchJob = viewLifecycleOwner.lifecycleScope.launch {
            repeat(CatalogConstants.INITIAL_PREFETCH_BATCHES) {
                if (!repository.hasMoreSections()) return@launch
                val more = runCatching { repository.loadNextCategorySectionBatch() }.getOrDefault(emptyList())
                if (more.isEmpty()) return@launch
                sectionAdapter?.appendSections(more.map { it.toTvPosterRow() })
            }
        }
    }

    private fun setupCategoryScrollListener() {
        if (scrollListenerAttached) return
        // Trama: misma causa que el crash de prefetchCategoryBatches() -- esta función se llama
        // desde loadFixedRows()'s corrutina larga (viewLifecycleOwner.lifecycleScope.launch),
        // que puede seguir corriendo brevemente tras onDestroyView() si la cancelación
        // cooperativa no llega a tiempo. `binding` (BaseFragment.getBinding()) es un `!!` que
        // crashea con NullPointerException si la vista ya se destruyó -- `bindingOrNull` es la
        // versión segura que ya expone BaseFragment para justo este caso.
        val rvHome = bindingOrNull?.rvHome ?: return
        scrollListenerAttached = true
        rvHome.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updateNearFeedBottom(recyclerView)
                if (dy > 0 && isNearFeedBottom) {
                    loadMoreCategorySectionsIfNeeded()
                }
            }
        })
    }

    private fun updateNearFeedBottom(recyclerView: RecyclerView) {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        val total = recyclerView.adapter?.itemCount ?: 0
        isNearFeedBottom = total > 0 && lastVisible >= total - CatalogConstants.FEED_BOTTOM_THRESHOLD
    }

    private fun loadMoreCategorySectionsIfNeeded() {
        val repository = TramaApplication.from(requireContext()).container.homeCatalogRepository
        if (categorySectionsLoading || !repository.hasMoreSections() || !isNearFeedBottom) return

        categoryPrefetchJob?.cancel()
        categorySectionsLoading = true
        categoryScrollLoadJob?.cancel()
        categoryScrollLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val more = runCatching { repository.loadNextCategorySectionBatch() }.getOrDefault(emptyList())
            if (more.isNotEmpty()) {
                sectionAdapter?.appendSections(more.map { it.toTvPosterRow() })
            }
            categorySectionsLoading = false
            if (isNearFeedBottom && repository.hasMoreSections()) {
                loadMoreCategorySectionsIfNeeded()
            }
        }
    }

    override fun onDestroyView() {
        autoplayHandler.removeCallbacks(autoplayRunnable)
        categoryPrefetchJob?.cancel()
        categoryScrollLoadJob?.cancel()
        personalRowsObserversStarted = false
        fixedRowsReady = false
        sectionAdapter = null
        super.onDestroyView()
    }

    override fun canHandleBack(): Boolean = binding.rvHome.computeVerticalScrollOffset() != 0

    override fun handleBack(): Boolean {
        if (!canHandleBack()) return false
        returnFocusToHero()
        return true
    }

    companion object {
        private const val HERO_AUTOPLAY_INTERVAL_MS = 10_000L
    }
}
