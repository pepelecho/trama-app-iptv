package com.trama.trama.ui.androidtv.fragment

import android.content.Context
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.databinding.FragmentTvSearchBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.adapter.TvSearchSection
import com.trama.trama.ui.androidtv.adapter.TvSearchSectionAdapter
import com.trama.trama.ui.androidtv.decoration.TvHomeRowSpacingDecoration
import com.trama.trama.ui.androidtv.epg.EpgProgramActionsMenu
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.androidtv.options.TvOptionsFocus
import com.trama.trama.ui.androidtv.sports.TvSportsFloatingMenu
import com.trama.trama.ui.common.DelayedLoadingIndicator
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.content.Trama4DemoData
import com.trama.trama.ui.content.model.ProgramActionContext
import com.trama.trama.ui.content.model.ProgramItem
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.fragments.SearchViewModel
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.model.HomePosterItem
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem
import com.trama.trama.ui.search.SearchRecommendationsProvider
import com.trama.trama.ui.search.SearchResults
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Buscador en Android TV: mismo diseño y mismas secciones que
 * [com.trama.trama.ui.fragments.SearchFragment] (móvil) -- "¿Qué quieres encontrar?" + campo de
 * búsqueda; recomendaciones sin búsqueda activa; cine, series, programas y deportes con ella --,
 * servidas por el mismo [SearchViewModel]/[com.trama.trama.data.repository.SearchRepository]. Solo
 * cambia la presentación: filas horizontales D-pad en vez de scroll táctil, y el campo de texto de
 * Opciones TV ([TvOptionsFocus.installFieldRow]: la fila recibe el foco, OK abre el teclado, una
 * pulsación de ATRÁS lo cierra) en vez de un EditText que compite por el foco.
 *
 * La búsqueda es en vivo, como en móvil: los resultados se actualizan bajo el teclado mientras se
 * escribe (con el debounce del ViewModel) y son navegables en cuanto se cierra.
 */
class TvSearchFragment :
    BaseFragment<FragmentTvSearchBinding>(FragmentTvSearchBinding::inflate),
    BackNavigationConsumer {

    private lateinit var viewModel: SearchViewModel
    private lateinit var recommendationsProvider: SearchRecommendationsProvider
    private var sectionAdapter: TvSearchSectionAdapter? = null
    private var loadingIndicator: DelayedLoadingIndicator? = null

    /** Recomendaciones ya elegidas para esta visita. Se renuevan solo al BORRAR una búsqueda (como
     * móvil), no en cada re-emisión del estado: al volver de una ficha el estado se re-emite, y
     * barajar entonces cambiaría la fila bajo la tarjeta enfocada. */
    private var recommendationItems: List<HomePosterItem>? = null
    private var recommendationsJob: Job? = null
    private var lastStateHadQuery = false

    /** Secciones que hay ahora mismo en la lista (para no vaciarla mientras se calcula otra búsqueda). */
    private var shownSections: List<TvSearchSection> = emptyList()

    override fun initComponents() {
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.searchViewModelFactory()
        )[SearchViewModel::class.java]
        recommendationsProvider = SearchRecommendationsProvider(
            catalogRepository = container.catalogRepository,
            homeTmdbRepository = container.homeTmdbRepository
        )
        loadingIndicator = DelayedLoadingIndicator(binding.searchLoading).also {
            it.attach(viewLifecycleOwner.lifecycleScope)
        }
    }

    override fun initUi() {
        val adapter = TvSearchSectionAdapter(
            reminderManager = requireAppContainer().reminderManager,
            scope = viewLifecycleOwner.lifecycleScope,
            onProgramClick = ::onProgramClick,
            onNavigateToSearchField = ::focusSearchField,
            onNavigateToMenu = ::focusMenu
        )
        sectionAdapter = adapter
        binding.rvSearch.layoutManager = WholeRowLayoutManager(requireContext())
        binding.rvSearch.adapter = adapter
        binding.rvSearch.itemAnimator = null
        binding.rvSearch.addItemDecoration(
            TvHomeRowSpacingDecoration(resources.getDimensionPixelSize(R.dimen.tv_home_row_spacing))
        )
        setRandomPlaceholder()
        setupSearchField()
    }

    override fun initListeners() {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            runCatching { requireAppContainer().searchRepository.warmCaches() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { renderState(it) }
            }
        }
    }

    /** Igual que Deportes ([TvSportsFragment]): la fila enfocada se muestra ENTERA (título
     * incluido), no solo lo justo para que quepa la tarjeta. */
    private class WholeRowLayoutManager(context: Context) : LinearLayoutManager(context) {
        override fun requestChildRectangleOnScreen(
            parent: RecyclerView,
            child: View,
            rect: Rect,
            immediate: Boolean,
            focusedChildVisible: Boolean
        ): Boolean = super.requestChildRectangleOnScreen(
            parent,
            child,
            Rect(
                0,
                -getTopDecorationHeight(child),
                child.width,
                child.height + getBottomDecorationHeight(child)
            ),
            immediate,
            false
        )
    }

    // ---- Campo de búsqueda ----

    private fun setupSearchField() {
        TvOptionsFocus.installFieldRow(
            row = binding.searchBar,
            editText = binding.searchInput,
            onEditExit = {
                if (bindingOrNull != null && binding.searchInput.text.isNullOrEmpty()) setRandomPlaceholder()
            }
        )
        // installFieldRow solo resuelve OK/ATRÁS; la navegación desde el campo es de esta pantalla:
        // ABAJO entra en los resultados, IZQUIERDA abre el rail, y ARRIBA/DERECHA no llevan a
        // ningún sitio (se consumen para que el buscador de foco de Android no salte a otra vista).
        val fieldKeys = binding.searchBar.getTag(R.id.tag_tv_options_row_key) as? View.OnKeyListener
        binding.searchBar.setOnKeyListener { view, keyCode, event ->
            if (fieldKeys?.onKey(view, keyCode, event) == true) return@setOnKeyListener true
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    TvDpadNavigation.focusFirstCardInContentRow(binding.rvSearch, rowPosition = 0)
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    focusMenu()
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }
        binding.searchInput.doAfterTextChanged { text ->
            viewModel.onQueryChanged(text?.toString().orEmpty())
        }
        // "Buscar" del teclado: los resultados ya están (búsqueda en vivo); solo cierra el teclado
        // y sale del modo edición, igual que ATRÁS (ver TvFieldEditText.onImeBack).
        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                binding.searchInput.onImeBack?.invoke() == true
            } else {
                false
            }
        }
    }

    private fun setRandomPlaceholder() {
        val texts = Trama4DemoData.searchPlaceholderTexts
        binding.searchInput.hint = texts[Random.nextInt(texts.size)]
    }

    private fun focusSearchField() {
        val binding = bindingOrNull ?: return
        binding.rvSearch.stopScroll()
        (binding.rvSearch.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
        binding.searchBar.requestFocus()
    }

    private fun focusMenu() {
        (activity as? TvMainActivity)?.focusRailMenu()
    }

    // ---- Resultados ----

    private fun renderState(state: SearchResults) {
        if (!state.hasQuery) {
            binding.searchMessage.isVisible = false
            loadingIndicator?.cancel()
            showRecommendations(refresh = lastStateHadQuery)
            lastStateHadQuery = false
            return
        }
        lastStateHadQuery = true
        recommendationsJob?.cancel()

        // Cada letra reinicia la búsqueda (el ViewModel vacía los resultados y las 4 secciones llegan
        // una a una): pintarlo tal cual encogía y estiraba la lista a cada pulsación (la pantalla
        // «se movía de arriba a abajo»). Con resultados ya en pantalla se mantienen hasta que la
        // búsqueda nueva termina, y se sustituyen de una vez. Sin resultados previos, se pinta
        // progresivamente como siempre.
        if (state.isSearching && shownSections.isNotEmpty()) return

        val sections = buildList {
            if (state.movies.isNotEmpty()) {
                add(TvSearchSection.PosterRow(TvSearchSection.KEY_MOVIES, getString(R.string.cine), state.movies))
            }
            if (state.series.isNotEmpty()) {
                add(TvSearchSection.PosterRow(TvSearchSection.KEY_SERIES, getString(R.string.series), state.series))
            }
            if (state.programs.isNotEmpty()) {
                add(TvSearchSection.ProgramRow(getString(R.string.search_programs), state.programs))
            }
            if (state.sports.isNotEmpty()) {
                add(TvSearchSection.SportsRow(getString(R.string.deportes), state.sports))
            }
        }
        shownSections = sections
        sectionAdapter?.submitSections(sections)
        binding.searchMessage.isVisible = state.isEmpty && !state.isSearching

        if (state.isSearching && sections.isEmpty()) {
            loadingIndicator?.show(viewLifecycleOwner.lifecycleScope)
        } else {
            loadingIndicator?.cancel()
        }
    }

    private fun showRecommendations(refresh: Boolean) {
        val cached = recommendationItems
        if (cached != null && !refresh) {
            submitRecommendations(cached)
            return
        }
        if (recommendationsJob?.isActive == true && !refresh) return
        shownSections = emptyList()
        sectionAdapter?.submitSections(emptyList())
        recommendationsJob?.cancel()
        recommendationsJob = viewLifecycleOwner.lifecycleScope.launch {
            val items = runCatching { recommendationsProvider.recommendations(RECOMMENDATIONS_LIMIT) }
                .getOrDefault(emptyList())
                .map(HomePosterMapper::fromCatalogItem)
            if (bindingOrNull == null) return@launch
            recommendationItems = items
            submitRecommendations(items)
        }
    }

    private fun submitRecommendations(items: List<HomePosterItem>) {
        val sections = if (items.isEmpty()) {
            emptyList()
        } else {
            listOf(
                TvSearchSection.PosterRow(
                    key = TvSearchSection.KEY_RECOMMENDATIONS,
                    title = getString(R.string.search_recommendations_title),
                    items = items
                )
            )
        }
        shownSections = emptyList() // recomendaciones: no cuentan como resultados que mantener
        sectionAdapter?.submitSections(sections)
    }

    // ---- Acciones sobre un programa ----

    /**
     * OK sobre un programa. En emisión: «Ver en directo» + «Añadir a mi lista». Futuro: el mismo
     * menú de acciones que la Guía TV ([EpgProgramActionsMenu]: recordar, grabar, programar
     * grabación, mi lista) -- las mismas acciones que ofrece la fila expandida en móvil, más las de
     * grabación que TV ya tiene en su guía.
     */
    private fun onProgramClick(item: ProgramItem, anchor: View) {
        val context = item.actionContext
        if (context == null) {
            Toast.makeText(requireContext(), R.string.search_program_no_channel, Toast.LENGTH_SHORT).show()
            return
        }
        val isOnAir = context.program.startTime <= System.currentTimeMillis()
        viewLifecycleOwner.lifecycleScope.launch {
            if (isOnAir) {
                showOnAirMenu(context, anchor)
            } else {
                EpgProgramActionsMenu.show(
                    activity = requireActivity(),
                    lifecycleOwner = viewLifecycleOwner,
                    anchor = anchor,
                    anchorRect = Rect(0, 0, anchor.width, anchor.height),
                    channel = context.channel,
                    program = context.program,
                    container = requireAppContainer()
                )
            }
        }
    }

    private suspend fun showOnAirMenu(context: ProgramActionContext, anchor: View) {
        val myListRepository = requireAppContainer().myListRepository
        val inList = runCatching {
            myListRepository.isTvProgramInList(context.channel, context.program)
        }.getOrDefault(false)
        if (bindingOrNull == null || !anchor.isAttachedToWindow) return

        val options = buildList {
            if (!context.channel.streamUrl.isNullOrBlank()) {
                add(
                    TvSportsFloatingMenu.Option(
                        iconRes = R.drawable.ic_play_circle,
                        label = getString(R.string.tv_watch_live),
                        action = { playChannel(context) }
                    )
                )
            }
            add(
                TvSportsFloatingMenu.Option(
                    iconRes = if (inList) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark,
                    label = getString(if (inList) R.string.my_list_remove_item else R.string.tv_add_to_my_list),
                    action = { toggleMyList(context) }
                )
            )
        }
        TvSportsFloatingMenu.show(anchor, options)
    }

    private fun toggleMyList(context: ProgramActionContext) {
        val appContext = requireContext().applicationContext
        val myListRepository = requireAppContainer().myListRepository
        viewLifecycleOwner.lifecycleScope.launch {
            val active = runCatching {
                myListRepository.toggleTvProgram(context.channel, context.program)
            }.getOrNull() ?: return@launch
            val messageRes = if (active) R.string.tv_program_added_to_list else R.string.tv_program_removed_from_list
            Toast.makeText(appContext, messageRes, Toast.LENGTH_SHORT).show()
        }
    }

    private fun playChannel(context: ProgramActionContext) {
        val channel = PlayerChannelItem.fromTvChannel(context.channel)
        if (channel == null) {
            Toast.makeText(requireContext(), R.string.tv_playback_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val activity = requireActivity()
        PlaybackLauncher.launchLive(
            context = activity,
            url = channel.streamUrl,
            title = channel.title,
            channel = channel
        ) {
            PlayerIntent.fromChannel(
                context = activity,
                channel = channel,
                channels = listOf(channel),
                isLive = true,
                zapScope = ZapChannelScope.ALL_CHANNELS
            )
        }
    }

    // ---- ATRÁS ----

    /** ATRÁS desde los resultados vuelve al campo de búsqueda; desde el campo, el comportamiento
     * normal de [TvMainActivity] (foco al rail). */
    override fun canHandleBack(): Boolean =
        bindingOrNull?.rvSearch?.findFocus() != null

    override fun handleBack(): Boolean {
        if (!canHandleBack()) return false
        focusSearchField()
        return true
    }

    override fun onDestroyView() {
        recommendationsJob?.cancel()
        loadingIndicator?.cancel()
        loadingIndicator = null
        sectionAdapter = null
        recommendationItems = null
        shownSections = emptyList()
        lastStateHadQuery = false
        super.onDestroyView()
    }

    companion object {
        private const val RECOMMENDATIONS_LIMIT = 16
    }
}
