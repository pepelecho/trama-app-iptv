package com.trama.trama.ui.catalog

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.trama.trama.ui.common.TramaAppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.constants.UiConstants
import com.trama.trama.core.util.ImageLoadLimits
import com.trama.trama.core.util.TextFormatter
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.adapter.CatalogEpisodeAdapter
import com.trama.trama.ui.catalog.adapter.CatalogGridAdapter
import com.trama.trama.ui.catalog.model.CatalogConstants
import com.trama.trama.ui.catalog.model.CatalogEnrichedDetails
import com.trama.trama.ui.catalog.model.CatalogEpisode
import com.trama.trama.ui.catalog.model.CatalogItem
import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.common.HorizontalRecyclerViewHelper
import com.trama.trama.ui.common.NestedScrollTouchHelper
import com.trama.trama.ui.common.extensions.toDisplayText
import com.trama.trama.ui.player.ExternalStreamLauncher
import com.trama.trama.ui.player.VodPlayerIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.graphics.toColorInt

class CatalogDetailsActivity : TramaAppCompatActivity() {

    private lateinit var kind: CatalogKind
    private lateinit var baseItem: CatalogItem
    private var displayItem: CatalogItem = CatalogItem(
        id = "",
        name = "",
        cover = null,
        kind = CatalogKind.MOVIES
    )
    private lateinit var episodeAdapter: CatalogEpisodeAdapter
    private var episodesBySeason: Map<Int, List<CatalogEpisode>> = emptyMap()
    private var resumeEpisode: CatalogEpisode? = null
    private var resumeProgress: Float = 0f
    private var resumePositionMs: Long = 0L
    /**
     * `true` si este título (película o serie) tiene una fila en el historial de reproducción,
     * con independencia de cuánto progreso tenga. Lo actualiza [mergeWatchHistory]; es la
     * condición para mostrar "Eliminar del historial" en el menú Más.
     */
    private var hasHistoryEntry: Boolean = false
    /** Evita recargar el mismo fondo (y el flash cover → backdrop). */
    private var boundHeaderImageUrl: String? = null

    private val detailRepository by lazy {
        TramaApplication.from(this).container.catalogDetailRepository
    }

    private val similarItemsResolver by lazy {
        TramaApplication.from(this).container.catalogSimilarItemsResolver
    }

    private val catalogRepository by lazy {
        TramaApplication.from(this).container.catalogRepository
    }

    private val myListRepository by lazy {
        TramaApplication.from(this).container.myListRepository
    }

    private val watchHistoryRepository by lazy {
        TramaApplication.from(this).container.watchHistoryRepository
    }
    private val playlistRepository by lazy {
        TramaApplication.from(this).container.playlistRepository
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_catalog_details)

        kind = CatalogKind.valueOf(
            intent.getStringExtra(CatalogConstants.EXTRA_KIND) ?: CatalogKind.MOVIES.name
        )

        setupWindowInsets()
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        setupMoreButton()

        CatalogDetailsIntent.getItem(intent)?.let { item ->
            startWithItem(item)
            return
        }

        val itemId = intent.getStringExtra(CatalogConstants.EXTRA_ITEM_ID).orEmpty()
        val playlistId = intent.getLongExtra(CatalogConstants.EXTRA_PLAYLIST_ID, -1L).takeIf { it > 0L }

        lifecycleScope.launch {
            val item = CatalogSession.findItem(kind, itemId)
                ?: catalogRepository.findItemById(kind, itemId, playlistId)
            if (item == null) {
                Toast.makeText(this@CatalogDetailsActivity, R.string.catalog_item_not_found, Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            startWithItem(item)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::baseItem.isInitialized) return
        lifecycleScope.launch {
            mergeWatchHistory()
            updateWatchButton()
            refreshEpisodeProgressBars()
        }
    }

    private fun refreshEpisodeProgressBars() {
        if (::episodeAdapter.isInitialized && displayItem.isSeries) {
            episodeAdapter.refreshProgressBars()
        }
    }

    private fun startWithItem(item: CatalogItem) {
        baseItem = item
        displayItem = item
        bindInitialUi()
        showLoading(true)

        lifecycleScope.launch {
            try {
                val enrichDeferred = async(Dispatchers.IO) { detailRepository.enrich(item) }
                val similarsDeferred = async(Dispatchers.IO) {
                    similarItemsResolver.resolve(CatalogSimilarItemsResolver.Request(item))
                }
                val localEpisodesDeferred = if (item.isSeries && item.episodes.isEmpty()) {
                    async(Dispatchers.IO) { detailRepository.loadLocalEpisodes(item) }
                } else {
                    null
                }

                localEpisodesDeferred?.await()?.takeIf { it.isNotEmpty() }?.let { episodes ->
                    displayItem = displayItem.copy(episodes = episodes)
                    bindSeriesUi(episodes)
                }

                applyEnrichedDetails(enrichDeferred.await())
                bindSimilars(similarsDeferred.await())
            } catch (_: Exception) {
                bindHeader(TextFormatter.resolveDetailBackdrop(displayItem.backdrop, displayItem.cover))
                bindMetadata(fromDisplayItem())
                bindSeriesUi(displayItem.episodes)
            } finally {
                mergeWatchHistory()
                bindSeriesUi(displayItem.episodes)
                updateWatchButton()
                refreshEpisodeProgressBars()
                showLoading(false)
            }
        }
    }

    /** Id de YouTube del tráiler si el panel lo trae (`youtube_trailer`); null = buscar por título. */
    private var trailerYoutubeId: String? = null

    private fun applyEnrichedDetails(enriched: CatalogEnrichedDetails) {
        trailerYoutubeId = enriched.youtubeTrailer
        val episodes = when {
            enriched.episodes.isNotEmpty() -> enriched.episodes
            displayItem.episodes.isNotEmpty() -> displayItem.episodes
            baseItem.episodes.isNotEmpty() -> baseItem.episodes
            else -> emptyList()
        }
        displayItem = baseItem.copy(
            name = enriched.title,
            plot = enriched.plot.orEmpty(),
            genre = enriched.genre,
            rating = enriched.rating,
            year = enriched.year,
            duration = enriched.duration,
            director = enriched.director,
            cast = enriched.cast,
            backdrop = enriched.backdropUrl,
            streamUrl = enriched.streamUrl,
            episodes = episodes
        )
        bindHeader(TextFormatter.resolveDetailBackdrop(enriched.backdropUrl, displayItem.cover))
        bindMetadata(enriched)
        bindSeriesUi(displayItem.episodes)
        lifecycleScope.launch {
            mergeWatchHistory()
            updateWatchButton()
            refreshEpisodeProgressBars()
        }
    }

    private fun bindSimilars(similars: List<CatalogItem>) {
        findViewById<RecyclerView>(R.id.similarsRecycler).apply {
            layoutManager = LinearLayoutManager(this@CatalogDetailsActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = CatalogGridAdapter(similars, CatalogGridAdapter.ItemLayout.HORIZONTAL)
            HorizontalRecyclerViewHelper.prepare(this)
        }
    }

    private fun setupWindowInsets() {
        val header = findViewById<View>(R.id.header)
        val scrollView = findViewById<View>(R.id.nestedScrollView)
        val progressContainer = findViewById<View>(R.id.progressBarContainer)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            header.updatePadding(top = systemBars.top)
            scrollView.updatePadding(bottom = systemBars.bottom)
            progressContainer.updatePadding(bottom = systemBars.bottom)
            insets
        }
    }

    private fun bindInitialUi() {
        // No pintar el póster como fondo provisional: si solo hay cover, se espera al enrich
        // (backdrop landscape) para evitar el flash cover → imagen final.
        val readyBackdrop = displayItem.backdrop?.takeIf {
            it.isNotBlank() && it != displayItem.cover
        }
        if (readyBackdrop != null) {
            bindHeader(readyBackdrop)
        } else {
            findViewById<TextView>(R.id.movieTitle).text = displayItem.name
        }
        bindMetadata(fromDisplayItem())
        bindSeriesUi(displayItem.episodes)
        lifecycleScope.launch {
            mergeWatchHistory()
            updateWatchButton()
            refreshEpisodeProgressBars()
        }
    }

    private fun fromDisplayItem(): CatalogEnrichedDetails {
        return CatalogEnrichedDetails(
            title = displayItem.name,
            genre = displayItem.genre,
            rating = displayItem.rating,
            year = displayItem.year,
            duration = displayItem.duration,
            director = displayItem.director,
            cast = displayItem.cast,
            plot = displayItem.plot.ifBlank { getString(R.string.catalog_loading) },
            backdropUrl = TextFormatter.resolveDetailBackdrop(displayItem.backdrop, displayItem.cover),
            streamUrl = displayItem.streamUrl,
            episodes = displayItem.episodes,
            seasonCount = displayItem.episodes.mapNotNull { it.season }.distinct().size
        )
    }

    private fun bindHeader(imageUrl: String?) {
        findViewById<TextView>(R.id.movieTitle).text = displayItem.name
        val normalized = imageUrl?.takeIf { it.isNotBlank() }
        if (normalized == null || normalized == boundHeaderImageUrl) return

        val background = findViewById<ImageView>(R.id.movieBackground)
        val hadImage = boundHeaderImageUrl != null
        boundHeaderImageUrl = normalized

        fun loadIntoBackground() {
            if (isDestroyed || isFinishing) return
            val (width, height) = ImageLoadLimits.sizeForView(background)
                ?: (ImageLoadLimits.MAX_DECODE_WIDTH_PX to ImageLoadLimits.MAX_DECODE_HEIGHT_PX)
            var request = Glide.with(this)
                .load(normalized)
                .apply(
                    RequestOptions()
                        .centerCrop()
                        .override(width, height)
                        .dontAnimate()
                )
                .error(R.drawable.movie_not_found)
            // Solo placeholder en la primera carga: evita un frame con arte distinto al final.
            if (!hadImage) {
                request = request.placeholder(R.drawable.background_movie)
            }
            request.into(background)
        }
        if (background.width > 0 && background.height > 0) {
            loadIntoBackground()
        } else {
            background.post { loadIntoBackground() }
        }
    }

    private fun bindMetadata(details: CatalogEnrichedDetails) {
        findViewById<TextView>(R.id.movieTitle).text = details.title
        findViewById<TextView>(R.id.genre).text = safeText(details.genre)
        findViewById<TextView>(R.id.rating).text = details.rating?.takeIf { it.isNotBlank() } ?: "N/A"
        findViewById<TextView>(R.id.year).text = safeText(details.year)

        val minutesView = findViewById<TextView>(R.id.minutes)
        val seasonsView = findViewById<TextView>(R.id.seasons)
        val separator = findViewById<TextView>(R.id.metadataSeparator)

        if (displayItem.isSeries) {
            minutesView.visibility = View.GONE
            seasonsView.visibility = View.VISIBLE
            separator.visibility = View.VISIBLE
            val count = details.seasonCount.takeIf { it > 0 }
                ?: details.episodes.mapNotNull { it.season }.distinct().size
            seasonsView.text = if (count > 0) {
                resources.getQuantityString(R.plurals.catalog_season_count, count, count)
            } else {
                safeText(null)
            }
        } else {
            seasonsView.visibility = View.GONE
            val duration = details.duration
            if (!duration.isNullOrBlank()) {
                minutesView.visibility = View.VISIBLE
                separator.visibility = View.VISIBLE
                minutesView.text = duration
            } else {
                minutesView.visibility = View.GONE
                separator.visibility = View.GONE
            }
        }

        findViewById<TextView>(R.id.synopsis).text = details.plot?.ifBlank {
            getString(R.string.catalog_no_info)
        } ?: getString(R.string.catalog_no_info)
        findViewById<TextView>(R.id.director).text = safeText(details.director)
        findViewById<TextView>(R.id.cast).text = safeText(details.cast)
    }

    private fun bindSeriesUi(episodes: List<CatalogEpisode>) {
        val seasonContainer = findViewById<LinearLayout>(R.id.seasonContainer)
        val seasonScroll = findViewById<HorizontalScrollView>(R.id.seasonScrollView)
        val seasonsLabel = findViewById<TextView>(R.id.seasonsLabel)
        val episodeRecycler = findViewById<RecyclerView>(R.id.episodeRecyclerView)

        if (!displayItem.isSeries) {
            seasonScroll.visibility = View.GONE
            seasonsLabel.visibility = View.GONE
            episodeRecycler.visibility = View.GONE
            return
        }

        episodesBySeason = episodes.groupBy { it.season ?: 0 }

        if (episodesBySeason.isEmpty()) {
            seasonScroll.visibility = View.GONE
            seasonsLabel.visibility = View.GONE
            episodeRecycler.visibility = View.GONE
            return
        }

        seasonScroll.visibility = View.VISIBLE
        seasonsLabel.visibility = View.VISIBLE
        episodeRecycler.visibility = View.VISIBLE

        episodeAdapter = CatalogEpisodeAdapter(
            onPlay = ::playEpisode,
            progressFor = { episode ->
                watchHistoryRepository.episodePlaybackProgress(displayItem, episode)
            }
        )
        episodeRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        episodeRecycler.adapter = episodeAdapter
        NestedScrollTouchHelper.disambiguateHorizontalScroll(seasonScroll)
        NestedScrollTouchHelper.disambiguateHorizontalScroll(episodeRecycler)

        seasonContainer.removeAllViews()
        episodesBySeason.keys.sorted().forEachIndexed { index, season ->
            val tab = TextView(this).apply {
                text = getString(R.string.catalog_season_tab, season).uppercase()
                setPadding(30, 15, 30, 15)
                textSize = 15f
                typeface = ResourcesCompat.getFont(this@CatalogDetailsActivity, R.font.fira_sans_extrabold)
                setTextColor(Color.WHITE)
                alpha = UiConstants.SEASON_TAB_UNSELECTED_ALPHA
                setOnClickListener {
                    highlightSeasonTab(seasonContainer, this)
                    episodeAdapter.submitList(episodesBySeason[season].orEmpty()) {
                        episodeRecycler.scrollToPosition(0)
                    }
                }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 25 }
            tab.layoutParams = params
            seasonContainer.addView(tab)
            if (index == 0) {
                highlightSeasonTab(seasonContainer, tab)
                episodeAdapter.submitList(episodesBySeason[season].orEmpty())
            }
        }
    }

    private fun highlightSeasonTab(container: LinearLayout, selected: TextView) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) as TextView
            child.setTextColor(Color.WHITE)
            child.alpha = UiConstants.SEASON_TAB_UNSELECTED_ALPHA
        }
        selected.setTextColor(UiConstants.SEASON_TAB_SELECTED_COLOR.toColorInt())
        selected.alpha = 1f
    }

    private fun setupMoreButton() {
        findViewById<Button>(R.id.dropdownButton).setOnClickListener { anchor ->
            lifecycleScope.launch {
                val inList = myListRepository.isCatalogItemInList(displayItem)
                showMoreMenu(anchor, inList)
            }
        }
    }

    private fun showMoreMenu(anchor: View, initiallyInList: Boolean) {
        PopupMenu(this, anchor).apply {
            menuInflater.inflate(R.menu.dropdown_menu, menu)
            menu.findItem(R.id.option_remove_from_history)?.isVisible = hasWatchHistory()
            menu.findItem(R.id.option_add_to_list)?.setTitle(
                if (initiallyInList) {
                    R.string.catalog_option_remove_from_list
                } else {
                    R.string.catalog_option_add_to_list
                }
            )
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.option_alternate_engine -> {
                        playWithAlternateEngine()
                        true
                    }
                    R.id.option_external_player -> {
                        val streamUrl = resolveExternalPlayerUrl()
                        if (streamUrl.isNullOrBlank()) {
                            Toast.makeText(this@CatalogDetailsActivity, R.string.catalog_no_stream_url, Toast.LENGTH_SHORT).show()
                        } else {
                            ExternalStreamLauncher.open(this@CatalogDetailsActivity, streamUrl, displayItem.name)
                        }
                        true
                    }
                    R.id.option_trailer -> {
                        CatalogTrailerLauncher.open(this@CatalogDetailsActivity, displayItem, trailerYoutubeId)
                        true
                    }
                    R.id.option_add_to_list -> {
                        lifecycleScope.launch { toggleListMembership(initiallyInList) }
                        true
                    }
                    R.id.option_remove_from_history -> {
                        removeFromHistory()
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    /** Se pone a true justo antes de lanzar la reproducción desde "Reproducir con motor
     *  alternativo"; [launchPlayback] lo consume. El resto del flujo es el de "Ver ahora". */
    private var alternateEngineForNextPlayback = false

    /**
     * Misma reproducción que el botón principal (película, o el episodio a reanudar / el
     * primero), pero con el motor contrario al configurado (Media3 ↔ LibVLC) solo esta vez.
     */
    private fun playWithAlternateEngine() {
        alternateEngineForNextPlayback = true
        if (displayItem.isSeries) {
            val episode = resumeEpisode ?: defaultEpisode(displayItem.episodes)
            if (episode != null) playEpisode(episode) else playMovie("")
        } else {
            playMovie(displayItem.streamUrl.orEmpty())
        }
        // launchPlayback la consume de forma síncrona; si playMovie/playEpisode salieron sin
        // reproducir (sin URL), que la marca no quede colgada para el siguiente "Ver ahora".
        alternateEngineForNextPlayback = false
    }

    private fun resolveExternalPlayerUrl(): String? =
        if (displayItem.isSeries) {
            (resumeEpisode ?: defaultEpisode(displayItem.episodes))?.streamUrl
        } else {
            displayItem.streamUrl
        }

    private suspend fun toggleListMembership(wasInList: Boolean) {
        val message = if (wasInList) {
            myListRepository.removeCatalogItem(displayItem)
            R.string.catalog_removed_from_list
        } else {
            val added = myListRepository.addCatalogItem(displayItem)
            if (added) R.string.catalog_added_to_list else R.string.catalog_already_in_list
        }
        Toast.makeText(this@CatalogDetailsActivity, message, Toast.LENGTH_SHORT).show()
    }

    /**
     * "Eliminar del historial" solo debe salir en el menú Más si el título tiene un historial:
     * cualquier fila en el historial de reproducción, sin importar el progreso (una peli que
     * solo se abrió, una serie con un capítulo empezado, etc.). Ver [hasHistoryEntry].
     */
    private fun hasWatchHistory(): Boolean = hasHistoryEntry

    private fun removeFromHistory() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                watchHistoryRepository.removeFromContinueWatching(displayItem)
            }

            // Estado local que ya no aplica tras borrar el historial (para el menú Más y para
            // que un "Ver ahora" posterior empiece de cero).
            hasHistoryEntry = false
            resumeProgress = 0f
            resumePositionMs = 0L

            // Series: refrescar la pantalla EN EL SITIO (barras de progreso de los capítulos y
            // botón de reproducción, que apunta al capítulo "seguir viendo"). En películas no
            // hay nada visible que refrescar, así que no se toca.
            if (displayItem.isSeries) {
                resumeEpisode = null
                displayItem = displayItem.copy(
                    progress = 0f,
                    resumeSeason = null,
                    resumeEpisode = null,
                    resumeEpisodeId = null,
                    resumeEpisodeTitle = null,
                    resumePositionMs = 0L,
                    resumeDurationMs = 0L
                )
                updateWatchButton()
                refreshEpisodeProgressBars()
            }

            Toast.makeText(
                this@CatalogDetailsActivity,
                R.string.catalog_removed_from_history,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private suspend fun mergeWatchHistory() {
        val stored = withContext(Dispatchers.IO) {
            watchHistoryRepository.getStoredItem(displayItem)
        }
        hasHistoryEntry = stored != null
        if (stored == null) return

        resumeProgress = stored.progress
        resumePositionMs = stored.resumePositionMs
        displayItem = displayItem.copy(
            progress = stored.progress,
            streamUrl = displayItem.streamUrl ?: stored.streamUrl,
            resumeSeason = stored.resumeSeason,
            resumeEpisode = stored.resumeEpisode,
            resumeEpisodeId = stored.resumeEpisodeId,
            resumeEpisodeTitle = stored.resumeEpisodeTitle,
            resumePositionMs = stored.resumePositionMs,
            resumeDurationMs = stored.resumeDurationMs
        )

        if (displayItem.isSeries && displayItem.episodes.isNotEmpty()) {
            resumeEpisode = findEpisode(
                episodes = displayItem.episodes,
                season = stored.resumeSeason,
                episode = stored.resumeEpisode,
                episodeId = stored.resumeEpisodeId
            ) ?: defaultEpisode(displayItem.episodes)
        }
    }

    private fun updateWatchButton() {
        val button = findViewById<Button>(R.id.streamButton)
        if (displayItem.isSeries) {
            val episode = resumeEpisode ?: defaultEpisode(displayItem.episodes)
            if (episode == null || episode.streamUrl.isNullOrBlank()) {
                button.visibility = View.GONE
                return
            }
            resumeEpisode = episode
            button.visibility = View.VISIBLE
            button.text = formatWatchEpisodeLabel(episode)
            button.setOnClickListener { playEpisode(episode) }
            return
        }

        val streamUrl = displayItem.streamUrl
        if (streamUrl.isNullOrBlank()) {
            button.visibility = View.GONE
            return
        }
        button.visibility = View.VISIBLE
        button.text = getString(R.string.ver_ahora)
        button.setOnClickListener { playMovie(streamUrl) }
    }

    private fun playMovie(url: String) {
        if (url.isBlank()) {
            Toast.makeText(this, R.string.catalog_no_stream_url, Toast.LENGTH_SHORT).show()
            return
        }
        val catalogItem = displayItem.copy(streamUrl = url, progress = resumeProgress, resumePositionMs = resumePositionMs)
        launchPlayback(
            url = url,
            catalogItem = catalogItem,
            title = displayItem.name,
            resumeProgress = playbackResumeProgress(resumeProgress),
            resumePositionMs = resumePositionMs
        )
    }

    private fun playEpisode(episode: CatalogEpisode) {
        val url = episode.streamUrl
        if (url.isNullOrBlank()) {
            Toast.makeText(this, R.string.catalog_no_stream_url, Toast.LENGTH_SHORT).show()
            return
        }

        val isSameEpisode = resumeEpisode?.id == episode.id
        // Otro episodio que el último visto: se reanuda donde se quedó ESE episodio, si se había
        // empezado. Abrirlo desde cero hacía que el primer guardado pisara su progreso (p. ej. al
        // volver al 1x01 tras abrir por error el 2x02).
        val saved = if (isSameEpisode) null else watchHistoryRepository.episodeResumeState(displayItem, episode)
        val progress = if (isSameEpisode) resumeProgress else saved?.progress ?: 0f
        val positionMs = if (isSameEpisode) resumePositionMs else saved?.positionMs ?: 0L
        val catalogItem = displayItem.copy(
            streamUrl = url,
            progress = progress,
            resumePositionMs = positionMs,
            resumeDurationMs = if (isSameEpisode) displayItem.resumeDurationMs else saved?.durationMs ?: 0L,
            resumeSeason = episode.season,
            resumeEpisode = episode.episode,
            resumeEpisodeId = episode.id,
            resumeEpisodeTitle = episode.title
        )

        resumeEpisode = episode
        launchPlayback(
            url = url,
            catalogItem = catalogItem,
            title = buildEpisodePlayerTitle(episode),
            resumeProgress = playbackResumeProgress(progress),
            resumePositionMs = positionMs
        )
    }

    private fun launchPlayback(
        url: String,
        catalogItem: CatalogItem,
        title: String,
        resumeProgress: Float,
        resumePositionMs: Long
    ) {
        // Se consume aquí: solo afecta a ESTA reproducción (ver playWithAlternateEngine).
        val alternateEngine = alternateEngineForNextPlayback
        alternateEngineForNextPlayback = false
        lifecycleScope.launch {
            // 2026-10-03: el User-Agent configurado en la lista solo llegaba al directo; el VOD salía
            // siempre con el UA por defecto del motor. Se resuelve desde la lista del elemento.
            val playlistUserAgent = withContext(Dispatchers.IO) {
                watchHistoryRepository.markStarted(catalogItem)
                catalogItem.playlistId?.let { playlistRepository.getPlaylistById(it)?.userAgent }
            }
            this@CatalogDetailsActivity.resumeProgress = catalogItem.progress
            this@CatalogDetailsActivity.resumePositionMs = catalogItem.resumePositionMs
            updateWatchButton()
            startActivity(
                VodPlayerIntent.create(
                    context = this@CatalogDetailsActivity,
                    videoUrl = url,
                    userAgent = playlistUserAgent,
                    title = title,
                    catalogItem = catalogItem,
                    resumeProgress = resumeProgress,
                    resumePositionMs = resumePositionMs,
                    useAlternateEngine = alternateEngine
                )
            )
        }
    }

    private fun playbackResumeProgress(storedProgress: Float): Float {
        if (resumePositionMs >= WatchHistoryRepository.MIN_RESUME_POSITION_MS) {
            return storedProgress
        }
        return if (storedProgress >= WatchHistoryRepository.RESUME_PLAYBACK_MIN_PROGRESS) {
            storedProgress
        } else {
            0f
        }
    }

    private fun formatWatchEpisodeLabel(episode: CatalogEpisode): String {
        val season = episode.season ?: 1
        val episodeNumber = episode.episode ?: 1
        return getString(R.string.catalog_watch_episode, season, episodeNumber)
    }

    private fun buildEpisodePlayerTitle(episode: CatalogEpisode): String {
        val season = episode.season ?: 1
        val episodeNumber = (episode.episode ?: 1).toString().padStart(2, '0')
        return "${displayItem.name} · ${season}x$episodeNumber"
    }

    private fun defaultEpisode(episodes: List<CatalogEpisode>): CatalogEpisode? {
        if (episodes.isEmpty()) return null
        return episodes
            .sortedWith(compareBy({ it.season ?: Int.MAX_VALUE }, { it.episode ?: Int.MAX_VALUE }))
            .firstOrNull()
    }

    private fun findEpisode(
        episodes: List<CatalogEpisode>,
        season: Int?,
        episode: Int?,
        episodeId: String?
    ): CatalogEpisode? {
        episodeId?.takeIf { it.isNotBlank() }?.let { id ->
            episodes.find { it.id == id }?.let { return it }
        }
        if (season != null && episode != null) {
            episodes.find { it.season == season && it.episode == episode }?.let { return it }
        }
        return null
    }

    private fun showLoading(visible: Boolean) {
        findViewById<View>(R.id.progressBarContainer).visibility =
            if (visible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.loadingDots).visibility =
            if (visible) View.VISIBLE else View.GONE
    }

    private fun safeText(value: String?): String =
        value.toDisplayText(getString(R.string.catalog_no_info))
}
