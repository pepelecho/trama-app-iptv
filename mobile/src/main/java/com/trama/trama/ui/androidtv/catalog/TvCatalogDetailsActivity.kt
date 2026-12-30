package com.trama.trama.ui.androidtv.catalog

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.doOnLayout
import androidx.core.view.isNotEmpty
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.constants.UiConstants
import com.trama.trama.core.util.ImageLoadLimits
import com.trama.trama.core.util.TextFormatter
import com.trama.trama.data.model.catalog.CatalogEnrichedDetails
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.databinding.ActivityTvCatalogDetailsBinding
import com.trama.trama.databinding.DialogTvDetailsSynopsisBinding
import com.trama.trama.ui.androidtv.adapter.TvPosterRowAdapter
import com.trama.trama.ui.catalog.CatalogDetailsIntent
import com.trama.trama.ui.catalog.CatalogSession
import com.trama.trama.ui.catalog.CatalogSimilarItemsResolver
import com.trama.trama.ui.catalog.CatalogTrailerLauncher
import com.trama.trama.ui.catalog.model.CatalogConstants
import com.trama.trama.ui.common.TramaAppCompatActivity
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.player.ExternalStreamLauncher
import com.trama.trama.ui.player.VodPlayerIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ficha de detalle de película/serie en Android TV: mismas secciones, mismos repositorios y
 * misma lógica de negocio que [com.trama.trama.ui.catalog.CatalogDetailsActivity] (móvil) --
 * metadatos, sinopsis, temporadas/episodios (series), "más como esto" -- adaptada a mando:
 * tarjetas y pestañas focusables, sin el menú "Más" en PopupMenu (poco cómodo por D-pad) --
 * "Mi lista" es un botón directo en su lugar.
 *
 * Estructura visual (distinta del móvil): el backdrop HORIZONTAL queda fijo a pantalla completa
 * y todo el contenido se desplaza por encima. La primera pantalla es la información (sinopsis
 * a 3 líneas; si no cabe, "···" abre un diálogo con el texto completo); al bajar suben las
 * temporadas/episodios y los similares. El scroll va por secciones según dónde esté el foco
 * (ver [TvDetailsScrollView] y [scrollToFocusedSection]), no por el auto-scroll del sistema.
 */
class TvCatalogDetailsActivity : TramaAppCompatActivity() {

    private lateinit var binding: ActivityTvCatalogDetailsBinding

    private lateinit var kind: CatalogKind
    private lateinit var baseItem: CatalogItem
    private var displayItem: CatalogItem = CatalogItem(id = "", name = "", cover = null, kind = CatalogKind.MOVIES)

    private var episodeAdapter: TvEpisodeRowAdapter? = null
    private var episodesBySeason: Map<Int, List<CatalogEpisode>> = emptyMap()
    private var resumeEpisode: CatalogEpisode? = null
    private var resumeProgress: Float = 0f
    private var resumePositionMs: Long = 0L
    private var boundBackdropUrl: String? = null
    private var boundEpisodes: List<CatalogEpisode>? = null
    private var selectedSeasonTab: TextView? = null
    private var fullSynopsis: String = ""
    private var synopsisDialog: Dialog? = null

    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { oldFocus, newFocus ->
        onContentFocusChanged(oldFocus, newFocus)
    }

    private val detailRepository by lazy { TramaApplication.from(this).container.catalogDetailRepository }
    private val similarItemsResolver by lazy { TramaApplication.from(this).container.catalogSimilarItemsResolver }
    private val catalogRepository by lazy { TramaApplication.from(this).container.catalogRepository }
    private val myListRepository by lazy { TramaApplication.from(this).container.myListRepository }
    private val watchHistoryRepository by lazy { TramaApplication.from(this).container.watchHistoryRepository }
    private val playlistRepository by lazy { TramaApplication.from(this).container.playlistRepository }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTvCatalogDetailsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        kind = CatalogKind.valueOf(intent.getStringExtra(CatalogConstants.EXTRA_KIND) ?: CatalogKind.MOVIES.name)
        binding.detailsWatchButton.setOnClickListener { onWatchButtonClick() }
        binding.detailsMyListButton.setOnClickListener { toggleListMembership() }
        binding.detailsSynopsisMore.setOnClickListener { showSynopsisDialog() }
        setupActionButtons()
        setupScrollBehaviour()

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
                Toast.makeText(this@TvCatalogDetailsActivity, R.string.catalog_item_not_found, Toast.LENGTH_SHORT).show()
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
            episodeAdapter?.refreshProgressBars()
        }
    }

    override fun onDestroy() {
        binding.detailsRoot.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(focusListener)
        synopsisDialog?.dismiss()
        synopsisDialog = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // Scroll por secciones sobre el fondo fijo
    // ------------------------------------------------------------------

    private fun setupScrollBehaviour() {
        binding.detailsRoot.doOnLayout { root ->
            // La información ocupa casi toda la primera pantalla; el resto deja asomar la
            // siguiente sección (pestañas de temporada / similares) por abajo.
            // post: cambiar el alto mínimo dentro del propio pase de layout forzaba un segundo
            // pase ("requestLayout() improperly called", visto en logcat del Streamer).
            root.post { binding.detailsHero.minimumHeight = (root.height * HERO_HEIGHT_FRACTION).toInt() }
        }
        binding.detailsScroll.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ -> applyScrollEffects(scrollY) }
        )
        binding.detailsRoot.viewTreeObserver.addOnGlobalFocusChangeListener(focusListener)
    }

    /** El fondo no se mueve: solo se oscurece, y la información se desvanece al subir. */
    private fun applyScrollEffects(scrollY: Int) {
        val screenHeight = binding.detailsRoot.height.takeIf { it > 0 } ?: return
        val scrimProgress = (scrollY / (screenHeight * SCRIM_FULL_AT_FRACTION)).coerceIn(0f, 1f)
        binding.detailsScrim.alpha = scrimProgress * SCRIM_MAX_ALPHA
        val heroProgress = (scrollY / (screenHeight * HERO_FADE_OUT_AT_FRACTION)).coerceIn(0f, 1f)
        binding.detailsHero.alpha = 1f - heroProgress
    }

    private fun onContentFocusChanged(oldFocus: View?, newFocus: View?) {
        if (newFocus == null) return
        val seasonContainer = binding.detailsSeasonContainer
        if (newFocus.parent === seasonContainer && newFocus is TextView) {
            val selected = selectedSeasonTab
            val enteringTabs = oldFocus?.parent !== seasonContainer
            if (enteringTabs && selected != null && selected !== newFocus) {
                // Al entrar en las pestañas desde otra fila, el foco va a la temporada activa:
                // la búsqueda geométrica del sistema podía caer en otra y cambiarla sin querer.
                newFocus.post { selected.requestFocus() }
                return
            }
            selectSeasonTab(newFocus)
        }
        scrollToFocusedSection(newFocus)
    }

    private fun scrollToFocusedSection(focused: View) {
        val section = sectionOf(focused) ?: return
        val scroll = binding.detailsScroll
        val maxScroll = (binding.detailsContent.height - scroll.height).coerceAtLeast(0)
        val target = if (section === binding.detailsHero) {
            0
        } else {
            val topOffset = (scroll.height * SECTION_TOP_OFFSET_FRACTION).toInt()
            (section.top - topOffset).coerceIn(0, maxScroll)
        }
        if (target != scroll.scrollY) scroll.smoothScrollTo(0, target)
    }

    /** Sección (hijo directo de detailsContent) que contiene a [view], o null si está fuera. */
    private fun sectionOf(view: View): View? {
        var current: View = view
        while (true) {
            val parent = current.parent as? View ?: return null
            if (parent === binding.detailsContent) return current
            current = parent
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
                episodeAdapter?.refreshProgressBars()
                showLoading(false)
                requestInitialFocus()
            }
        }
    }

    /** true en cuanto el usuario pulsa cualquier tecla: a partir de ahí el foco es suyo. */
    private var userHasNavigated = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) userHasNavigated = true
        return super.dispatchKeyEvent(event)
    }

    /**
     * Foco por defecto = "Ver ahora". Mientras carga, el botón puede estar oculto (aún no hay
     * URL) y el sistema deja el foco en otro icono de la fila; en cuanto "Ver ahora" aparece se
     * le devuelve el foco -- pero solo si el usuario todavía no ha tocado el mando, para no
     * robárselo a mitad de navegación. Se llama al terminar la carga y desde updateWatchButton.
     */
    private fun requestInitialFocus() {
        if (userHasNavigated) return
        binding.detailsWatchButton.post {
            if (userHasNavigated || isFinishing || isDestroyed) return@post
            if (binding.detailsWatchButton.isVisible()) {
                if (!binding.detailsWatchButton.hasFocus()) binding.detailsWatchButton.requestFocus()
            } else if (!binding.detailsRoot.hasFocus()) {
                binding.detailsMyListButton.requestFocus()
            }
        }
    }

    private fun View.isVisible() = visibility == View.VISIBLE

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
            episodeAdapter?.refreshProgressBars()
        }
    }

    private fun bindSimilars(similars: List<CatalogItem>) {
        binding.detailsSimilarSection.visibility = if (similars.isEmpty()) View.GONE else View.VISIBLE
        binding.detailsSimilarRecycler.apply {
            layoutManager = LinearLayoutManager(this@TvCatalogDetailsActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = TvPosterRowAdapter(similars.map(HomePosterMapper::fromCatalogItem), wrapAtEnd = false)
        }
    }

    private fun bindInitialUi() {
        val readyBackdrop = displayItem.backdrop?.takeIf { it.isNotBlank() && it != displayItem.cover }
        if (readyBackdrop != null) {
            bindHeader(readyBackdrop)
        } else {
            binding.detailsTitle.text = displayItem.name
        }
        bindMetadata(fromDisplayItem())
        bindSeriesUi(displayItem.episodes)
        lifecycleScope.launch {
            mergeWatchHistory()
            updateWatchButton()
            episodeAdapter?.refreshProgressBars()
        }
    }

    private fun fromDisplayItem(): CatalogEnrichedDetails = CatalogEnrichedDetails(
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

    private fun bindHeader(imageUrl: String?) {
        binding.detailsTitle.text = displayItem.name
        val normalized = imageUrl?.takeIf { it.isNotBlank() }
        if (normalized == null || normalized == boundBackdropUrl) return

        val background = binding.detailsBackdrop
        val hadImage = boundBackdropUrl != null
        boundBackdropUrl = normalized

        fun loadIntoBackground() {
            if (isDestroyed || isFinishing) return
            val (width, height) = ImageLoadLimits.sizeForView(background)
                ?: (ImageLoadLimits.MAX_DECODE_WIDTH_PX to ImageLoadLimits.MAX_DECODE_HEIGHT_PX)
            // fitCenter (no centerCrop): el bitmap conserva su proporción real y así se puede
            // saber si lo que llegó es un backdrop horizontal o solo la carátula vertical; el
            // recorte lo hace el scaleType del ImageView (ver backdropOrientationListener).
            var request = Glide.with(this)
                .load(normalized)
                .apply(RequestOptions().fitCenter().override(width, height).dontAnimate())
                .listener(backdropOrientationListener)
                .error(R.drawable.movie_not_found)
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

    /**
     * El fondo de TV es el backdrop horizontal (`backdrop_path`), a pantalla completa con
     * centerCrop. Si el proveedor no lo trae y lo único que llega es la carátula vertical, un
     * centerCrop la ampliaría hasta dejarla irreconocible: se muestra entera, a la derecha.
     */
    private val backdropOrientationListener = object : RequestListener<Drawable> {
        override fun onLoadFailed(
            e: GlideException?,
            model: Any?,
            target: Target<Drawable>,
            isFirstResource: Boolean
        ): Boolean {
            binding.detailsBackdrop.scaleType = ImageView.ScaleType.CENTER_CROP
            binding.detailsPosterFade.visibility = View.GONE
            return false
        }

        override fun onResourceReady(
            resource: Drawable,
            model: Any,
            target: Target<Drawable>?,
            dataSource: DataSource,
            isFirstResource: Boolean
        ): Boolean {
            val isHorizontal = resource.intrinsicWidth >= resource.intrinsicHeight
            binding.detailsBackdrop.scaleType =
                if (isHorizontal) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_END
            updatePosterFade(if (isHorizontal) null else resource)
            return false
        }
    }

    /**
     * Carátula vertical como fondo: nunca "sola". Se le superpone un fundido de su mismo ancho
     * (FIT_END la escala al alto de pantalla, así que ancho = alto × proporción) que funde su
     * borde izquierdo con el negro de la pantalla. [poster] null = backdrop horizontal, sin fundido.
     */
    private fun updatePosterFade(poster: Drawable?) {
        val fade = binding.detailsPosterFade
        val screenHeight = binding.detailsBackdrop.height
        if (poster == null || poster.intrinsicHeight <= 0 || screenHeight <= 0) {
            fade.visibility = View.GONE
            return
        }
        val posterWidth = (screenHeight.toFloat() * poster.intrinsicWidth / poster.intrinsicHeight).toInt()
        fade.layoutParams = fade.layoutParams.apply { width = posterWidth }
        fade.visibility = View.VISIBLE
    }

    private fun bindMetadata(details: CatalogEnrichedDetails) {
        binding.detailsTitle.text = details.title

        val rating = details.rating?.takeIf { it.isNotBlank() }
        binding.detailsRating.text = rating
        binding.detailsRating.visibility = if (rating != null) View.VISIBLE else View.GONE

        val year = details.year?.takeIf { it.isNotBlank() }
        binding.detailsYear.text = year
        binding.detailsYear.visibility = if (year != null) View.VISIBLE else View.GONE

        // Dato central: nº de temporadas (serie) o duración (película).
        val hasMiddle: Boolean
        if (displayItem.isSeries) {
            binding.detailsMinutes.visibility = View.GONE
            val count = details.seasonCount.takeIf { it > 0 }
                ?: details.episodes.mapNotNull { it.season }.distinct().size
            hasMiddle = count > 0
            binding.detailsSeasons.visibility = if (hasMiddle) View.VISIBLE else View.GONE
            if (hasMiddle) {
                binding.detailsSeasons.text =
                    resources.getQuantityString(R.plurals.catalog_season_count, count, count)
            }
        } else {
            binding.detailsSeasons.visibility = View.GONE
            val duration = details.duration?.takeIf { it.isNotBlank() }
            hasMiddle = duration != null
            binding.detailsMinutes.visibility = if (hasMiddle) View.VISIBLE else View.GONE
            binding.detailsMinutes.text = duration
        }
        binding.detailsMetadataSeparator.visibility =
            if (year != null && hasMiddle) View.VISIBLE else View.GONE

        val genre = details.genre?.takeIf { it.isNotBlank() }
        binding.detailsGenre.text = genre
        binding.detailsGenre.visibility = if (genre != null) View.VISIBLE else View.GONE
        binding.detailsGenreSeparator.visibility =
            if (genre != null && (year != null || hasMiddle)) View.VISIBLE else View.GONE

        bindCreditLine(binding.detailsDirector, R.string.catalog_director_label, details.director)
        bindCreditLine(binding.detailsCast, R.string.catalog_cast_label, details.cast)

        fullSynopsis = details.plot?.takeIf { it.isNotBlank() } ?: getString(R.string.catalog_no_info)
        binding.detailsSynopsis.text = fullSynopsis
        updateSynopsisMoreButton()
    }

    /** "Etiqueta: valor" en una sola línea (etiqueta atenuada); oculta la línea si no hay dato. */
    private fun bindCreditLine(view: TextView, labelRes: Int, value: String?) {
        val text = value?.takeIf { it.isNotBlank() }
        if (text == null) {
            view.visibility = View.GONE
            return
        }
        val label = getString(labelRes)
        view.text = SpannableStringBuilder(label).append(text).apply {
            setSpan(ForegroundColorSpan(CREDIT_LABEL_COLOR), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------------
    // Sinopsis: 3 líneas + "···" → diálogo con el texto completo
    // ------------------------------------------------------------------

    private fun updateSynopsisMoreButton() {
        val synopsis = binding.detailsSynopsis
        // post: el recorte solo se conoce con el texto ya maquetado a su ancho real.
        synopsis.post {
            val layout = synopsis.layout ?: return@post
            val lastLine = layout.lineCount - 1
            val truncated = lastLine >= 0 && layout.getEllipsisCount(lastLine) > 0
            val more = binding.detailsSynopsisMore
            val hadFocus = more.hasFocus()
            more.visibility = if (truncated) View.VISIBLE else View.GONE
            if (!truncated && hadFocus) binding.detailsWatchButton.requestFocus()
        }
    }

    private fun showSynopsisDialog() {
        if (synopsisDialog?.isShowing == true) return
        val dialogBinding = DialogTvDetailsSynopsisBinding.inflate(layoutInflater)
        dialogBinding.synopsisDialogTitle.text = binding.detailsTitle.text
        dialogBinding.synopsisDialogText.text = fullSynopsis
        val scrollView = dialogBinding.synopsisDialogScroll
        scrollView.maxHeightPx = (resources.displayMetrics.heightPixels * SYNOPSIS_DIALOG_MAX_TEXT_FRACTION).toInt()
        scrollView.defaultFocusHighlightEnabled = false

        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(dialogBinding.root)
            window?.apply {
                setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
                setLayout(dp(SYNOPSIS_DIALOG_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT)
                setDimAmount(SYNOPSIS_DIALOG_DIM)
            }
            // OK también cierra (BACK ya lo hace el propio Dialog); ↑/↓ los consume el ScrollView.
            // Solo cierra un OK pulsado Y soltado dentro del diálogo: así el "soltar" de la
            // pulsación que lo abrió nunca puede cerrarlo de rebote.
            var okPressedHere = false
            setOnKeyListener { d, keyCode, event ->
                val isOk = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                if (!isOk) return@setOnKeyListener false
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> okPressedHere = true
                    KeyEvent.ACTION_UP -> if (okPressedHere) d.dismiss()
                }
                true
            }
            setOnDismissListener { synopsisDialog = null }
        }
        synopsisDialog = dialog
        dialog.show()
        scrollView.post { scrollView.requestFocus() }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun bindSeriesUi(episodes: List<CatalogEpisode>) {
        if (!displayItem.isSeries || episodes.isEmpty()) {
            binding.detailsSeasonsSection.visibility = View.GONE
            return
        }
        // Se llama varias veces durante la carga (inicial, episodios locales, enriquecido):
        // si la lista no ha cambiado no se reconstruyen las pestañas, para no perder ni el
        // foco ni la temporada elegida.
        if (episodes == boundEpisodes && binding.detailsSeasonContainer.isNotEmpty()) return
        boundEpisodes = episodes

        episodesBySeason = episodes.groupBy { it.season ?: 0 }
        binding.detailsSeasonsSection.visibility = View.VISIBLE

        if (episodeAdapter == null) {
            episodeAdapter = TvEpisodeRowAdapter(
                onPlay = ::playEpisode,
                progressFor = { episode -> watchHistoryRepository.episodePlaybackProgress(displayItem, episode) }
            ).also {
                binding.detailsEpisodeRecycler.layoutManager =
                    LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
                binding.detailsEpisodeRecycler.adapter = it
                // Sin animador: refreshProgressBars() (al volver del reproductor) re-enlaza el
                // MISMO ViewHolder en vez de sustituirlo, así la tarjeta enfocada no pierde el
                // foco (si lo perdía, caía en la cabecera y la ficha subía arriba del todo).
                binding.detailsEpisodeRecycler.itemAnimator = null
            }
        }

        val seasonContainer = binding.detailsSeasonContainer
        val previousSeason = selectedSeasonTab?.tag as? Int
        val tabsHadFocus = seasonContainer.hasFocus()
        seasonContainer.removeAllViews()
        selectedSeasonTab = null

        val seasons = episodesBySeason.keys.sorted()
        val initialSeason = previousSeason?.takeIf { it in episodesBySeason } ?: seasons.first()
        seasons.forEach { season ->
            val tab = TextView(this).apply {
                tag = season
                text = getString(R.string.catalog_season_tab, season).uppercase()
                setPadding(dp(14), dp(8), dp(14), dp(10))
                textSize = 14f
                letterSpacing = 0.04f
                typeface = ResourcesCompat.getFont(this@TvCatalogDetailsActivity, R.font.fira_sans_medium)
                setTextColor(Color.WHITE)
                alpha = UiConstants.SEASON_TAB_UNSELECTED_ALPHA
                isFocusable = true
                setBackgroundResource(R.drawable.bg_tv_details_season_tab)
                // La temporada cambia al ENFOCAR la pestaña (ver onContentFocusChanged); el
                // click se mantiene por si llega de un ratón/puntero.
                setOnClickListener { selectSeasonTab(this) }
                // Extremos de la fila: ←/→ se quedan en la pestaña. Sin esto la búsqueda de foco
                // del sistema, al no haber nada más a ese lado, saltaba a la cabecera y la ficha
                // subía arriba del todo (mismo síntoma que tenía el último episodio).
                setOnKeyListener { view, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    val index = seasonContainer.indexOfChild(view)
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> index == seasonContainer.childCount - 1
                        KeyEvent.KEYCODE_DPAD_LEFT -> index == 0
                        else -> false
                    }
                }
            }
            tab.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
            seasonContainer.addView(tab)
            if (season == initialSeason) selectSeasonTab(tab)
        }
        if (tabsHadFocus) selectedSeasonTab?.let { tab -> tab.post { tab.requestFocus() } }
    }

    private fun selectSeasonTab(tab: TextView) {
        if (selectedSeasonTab === tab) return
        selectedSeasonTab?.let { previous ->
            previous.isSelected = false
            previous.alpha = UiConstants.SEASON_TAB_UNSELECTED_ALPHA
        }
        tab.isSelected = true
        tab.alpha = 1f
        selectedSeasonTab = tab
        val season = tab.tag as? Int ?: return
        episodeAdapter?.submitList(episodesBySeason[season].orEmpty())
        binding.detailsEpisodeRecycler.scrollToPosition(0)
    }

    private fun toggleListMembership() {
        lifecycleScope.launch {
            val wasInList = myListRepository.isCatalogItemInList(displayItem)
            val message = if (wasInList) {
                myListRepository.removeCatalogItem(displayItem)
                R.string.catalog_removed_from_list
            } else {
                val added = myListRepository.addCatalogItem(displayItem)
                if (added) R.string.catalog_added_to_list else R.string.catalog_already_in_list
            }
            Toast.makeText(this@TvCatalogDetailsActivity, message, Toast.LENGTH_SHORT).show()
            updateMyListButton(!wasInList)
        }
    }

    private fun updateMyListButton(inList: Boolean) {
        binding.detailsMyListButton.setImageResource(
            if (inList) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark
        )
        binding.detailsMyListButton.contentDescription = getString(
            if (inList) R.string.catalog_option_remove_from_list else R.string.catalog_option_add_to_list
        )
        // Si el foco está en el propio botón, la etiqueta visible debe reflejar el nuevo estado.
        if (actionLabelAnchor === binding.detailsMyListButton) showActionLabel(binding.detailsMyListButton)
    }

    /**
     * "Eliminar del historial": solo se ve si el título tiene una fila en el historial de
     * reproducción (una película empezada, una serie con algún capítulo empezado...). Mismo
     * criterio que la opción del menú "Más" del móvil.
     */
    private fun updateRemoveHistoryButton(hasHistory: Boolean) {
        val button = binding.detailsRemoveHistoryButton
        if (!hasHistory && button.hasFocus()) binding.detailsMyListButton.requestFocus()
        button.visibility = if (hasHistory) View.VISIBLE else View.GONE
    }

    /** Igual que en el móvil: borra la fila y su progreso, y refresca la ficha en el sitio. */
    private fun removeFromHistory() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { watchHistoryRepository.removeFromContinueWatching(displayItem) }
            resumeProgress = 0f
            resumePositionMs = 0L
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
                episodeAdapter?.refreshProgressBars()
            }
            updateRemoveHistoryButton(hasHistory = false)
            Toast.makeText(this@TvCatalogDetailsActivity, R.string.catalog_removed_from_history, Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun mergeWatchHistory() {
        val stored = withContext(Dispatchers.IO) { watchHistoryRepository.getStoredItem(displayItem) }
        updateMyListButton(myListRepository.isCatalogItemInList(displayItem))
        updateRemoveHistoryButton(hasHistory = stored != null)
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
        val button = binding.detailsWatchButton
        val playable: Boolean
        if (displayItem.isSeries) {
            val episode = (resumeEpisode ?: defaultEpisode(displayItem.episodes))
                ?.takeIf { !it.streamUrl.isNullOrBlank() }
            playable = episode != null
            if (episode != null) {
                resumeEpisode = episode
                button.text = formatWatchEpisodeLabel(episode)
            }
        } else {
            playable = !displayItem.streamUrl.isNullOrBlank()
            if (playable) button.setText(R.string.ver_ahora)
        }
        // Los tres dependen de tener una URL que reproducir; Tráiler y Mi lista, no.
        val visibility = if (playable) View.VISIBLE else View.GONE
        button.visibility = visibility
        binding.detailsAlternateEngineButton.visibility = visibility
        binding.detailsExternalPlayerButton.visibility = visibility
        if (playable) requestInitialFocus()
    }

    // ------------------------------------------------------------------
    // Fila de iconos (motor alternativo · reproductor externo · tráiler · mi lista)
    // ------------------------------------------------------------------

    private fun setupActionButtons() {
        binding.detailsAlternateEngineButton.setOnClickListener { playWithAlternateEngine() }
        binding.detailsExternalPlayerButton.setOnClickListener { openInExternalPlayer() }
        binding.detailsTrailerButton.setOnClickListener { CatalogTrailerLauncher.open(this, displayItem, trailerYoutubeId) }
        binding.detailsRemoveHistoryButton.setOnClickListener { removeFromHistory() }

        // Solo iconos; la descripción aparece debajo del que tiene el foco. El texto sale del
        // contentDescription para que "Mi lista" refleje siempre su estado actual.
        listOf(
            binding.detailsAlternateEngineButton,
            binding.detailsExternalPlayerButton,
            binding.detailsTrailerButton,
            binding.detailsMyListButton,
            binding.detailsRemoveHistoryButton
        ).forEach { icon ->
            icon.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) showActionLabel(view) else hideActionLabel(view)
            }
        }
    }

    private var actionLabelAnchor: View? = null

    /** Centra la etiqueta bajo [anchor] dentro de su franja de alto fijo (no mueve nada más). */
    private fun showActionLabel(anchor: View) {
        val label = binding.detailsActionLabel
        actionLabelAnchor = anchor
        label.text = anchor.contentDescription
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val row = anchor.parent as View
        val anchorCenter = row.left + anchor.left + anchor.width / 2f - binding.detailsActionLabelStrip.left
        label.translationX = (anchorCenter - label.measuredWidth / 2f).coerceAtLeast(0f)
        label.visibility = View.VISIBLE
    }

    private fun hideActionLabel(anchor: View) {
        // Al pasar de un icono a otro, el "pierde foco" del anterior puede llegar después del
        // "gana foco" del nuevo: solo oculta quien sigue siendo el dueño de la etiqueta.
        if (actionLabelAnchor !== anchor) return
        actionLabelAnchor = null
        binding.detailsActionLabel.visibility = View.INVISIBLE
    }

    /** Se pone a true justo antes de reproducir desde el icono de motor alternativo;
     *  [launchPlayback] lo consume de forma síncrona. El resto del flujo es el de "Ver ahora". */
    private var alternateEngineForNextPlayback = false

    /**
     * Misma reproducción que el botón principal, pero con el motor contrario al configurado
     * (Media3 ↔ LibVLC) solo esta vez. Idéntico a la opción del menú "Más" del móvil.
     */
    private fun playWithAlternateEngine() {
        alternateEngineForNextPlayback = true
        onWatchButtonClick()
        alternateEngineForNextPlayback = false
    }

    /** Igual que "Ver en reproductor externo" del móvil: película, o el episodio a reanudar. */
    private fun openInExternalPlayer() {
        val streamUrl = if (displayItem.isSeries) {
            (resumeEpisode ?: defaultEpisode(displayItem.episodes))?.streamUrl
        } else {
            displayItem.streamUrl
        }
        if (streamUrl.isNullOrBlank()) {
            Toast.makeText(this, R.string.catalog_no_stream_url, Toast.LENGTH_SHORT).show()
        } else {
            ExternalStreamLauncher.open(this, streamUrl, displayItem.name)
        }
    }

    private fun onWatchButtonClick() {
        if (displayItem.isSeries) {
            (resumeEpisode ?: defaultEpisode(displayItem.episodes))?.let(::playEpisode)
        } else {
            displayItem.streamUrl?.let(::playMovie)
        }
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
            this@TvCatalogDetailsActivity.resumeProgress = catalogItem.progress
            this@TvCatalogDetailsActivity.resumePositionMs = catalogItem.resumePositionMs
            updateWatchButton()
            startActivity(
                VodPlayerIntent.create(
                    context = this@TvCatalogDetailsActivity,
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
        if (resumePositionMs >= WatchHistoryRepository.MIN_RESUME_POSITION_MS) return storedProgress
        return if (storedProgress >= WatchHistoryRepository.RESUME_PLAYBACK_MIN_PROGRESS) storedProgress else 0f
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
        return episodes.sortedWith(compareBy({ it.season ?: Int.MAX_VALUE }, { it.episode ?: Int.MAX_VALUE })).firstOrNull()
    }

    private fun findEpisode(episodes: List<CatalogEpisode>, season: Int?, episode: Int?, episodeId: String?): CatalogEpisode? {
        episodeId?.takeIf { it.isNotBlank() }?.let { id -> episodes.find { it.id == id }?.let { return it } }
        if (season != null && episode != null) {
            episodes.find { it.season == season && it.episode == episode }?.let { return it }
        }
        return null
    }

    private fun showLoading(visible: Boolean) {
        binding.detailsLoading.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private companion object {
        /** Fracción de pantalla que ocupa la información; el resto deja asomar la fila siguiente. */
        const val HERO_HEIGHT_FRACTION = 0.80f
        /** Margen superior (fracción de pantalla) al que se coloca la sección enfocada. */
        const val SECTION_TOP_OFFSET_FRACTION = 0.14f
        const val SCRIM_MAX_ALPHA = 0.72f
        const val SCRIM_FULL_AT_FRACTION = 0.6f
        const val HERO_FADE_OUT_AT_FRACTION = 0.35f
        const val SYNOPSIS_DIALOG_WIDTH_DP = 560
        const val SYNOPSIS_DIALOG_MAX_TEXT_FRACTION = 0.55f
        const val SYNOPSIS_DIALOG_DIM = 0.75f
        val CREDIT_LABEL_COLOR = "#99FFFFFF".toColorInt()
    }
}
