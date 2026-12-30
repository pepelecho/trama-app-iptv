package com.trama.trama.ui.androidtv.fragment

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.sports.SportsContentSection
import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.data.model.sports.SportsUiState
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.repository.HomeLiveRepository
import com.trama.trama.databinding.FragmentTvSportsBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.adapter.TvSportsSection
import com.trama.trama.ui.androidtv.decoration.TvHomeRowSpacingDecoration
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.androidtv.navigation.emptyStateKeyListener
import com.trama.trama.ui.androidtv.adapter.TvSportsSectionAdapter
import com.trama.trama.ui.androidtv.sports.TvSportsMoreIntent
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.content.model.SportsCardItem
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.fragments.SportsViewModel
import com.trama.trama.ui.home.model.HomeSliderItem
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Deportes en Android TV: mismas secciones que
 * [com.trama.trama.ui.fragments.SportsFragment] (móvil) -- slider de canales en vivo, en directo,
 * destacados, torneos, deportes, hoy, mañana, más eventos -- servidas por el mismo
 * [SportsViewModel]/[com.trama.trama.data.repository.SportsRepository], en filas horizontales
 * D-pad en vez de scroll táctil. Sin Hero (a diferencia de
 * [com.trama.trama.ui.androidtv.fragment.TvHomeFragment]): la fila 0 es ya contenido real, ver
 * [com.trama.trama.ui.androidtv.viewholder.TvSportsEventRowViewHolder].
 */
class TvSportsFragment :
    BaseFragment<FragmentTvSportsBinding>(FragmentTvSportsBinding::inflate),
    BackNavigationConsumer {

    private lateinit var viewModel: SportsViewModel
    private var sectionAdapter: TvSportsSectionAdapter? = null

    // Guía (EPG) del slider de canales deportivos -- ver [syncChannelSlider].
    private var sliderKeys: List<String?> = emptyList()
    private var sliderItems: List<HomeSliderItem> = emptyList()
    private var sliderEntries: List<TvGuideChannelEntry> = emptyList()
    private var sliderGeneration = 0
    private var sliderEpgJob: Job? = null

    override fun initComponents() {
        viewModel = ViewModelProvider(
            this,
            requireAppContainer().sportsViewModelFactory()
        )[SportsViewModel::class.java]
    }

    override fun initUi() {
        val adapter = TvSportsSectionAdapter(
            reminderManager = requireAppContainer().reminderManager,
            scope = viewLifecycleOwner.lifecycleScope,
            onChannelClick = ::playSportsChannel,
            onCardClick = ::openCardEventsList,
            onSeeMore = ::openSeeMore,
            onSeeMoreCards = ::openSeeMoreCards,
            onNavigateToMenu = ::focusMenu
        )
        sectionAdapter = adapter
        binding.rvSports.layoutManager = WholeRowLayoutManager(requireContext())
        binding.rvSports.adapter = adapter
        // Misma separación vertical entre filas que Inicio.
        binding.rvSports.addItemDecoration(
            TvHomeRowSpacingDecoration(resources.getDimensionPixelSize(R.dimen.tv_home_row_spacing))
        )
        // Sin contenido, el mensaje es lo único enfocable (como en Grabaciones): IZQUIERDA lleva al menú.
        binding.sportsMessage.setOnKeyListener(emptyStateKeyListener(::focusMenu))
    }

    /**
     * Al enfocar una tarjeta, RecyclerView solo desplaza lo justo para que ESA tarjeta sea
     * visible (y ese ajuste cancela el smoothScrollToPosition de [TvDpadNavigation]): al volver
     * con ARRIBA a la fila 0 el título ("Tus canales deportivos") se quedaba cortado fuera de
     * pantalla y no había forma de recuperar la posición original. Aquí el rectángulo pedido se
     * amplía a la fila ENTERA (título incluido), así que cada fila enfocada se ve completa y la
     * fila 0 devuelve la lista a su posición inicial.
     */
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
            // Con la separación entre filas incluida (ItemDecoration): así la fila 0 vuelve
            // EXACTAMENTE a la posición inicial de la lista, no unos dp por debajo.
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

    override fun initListeners() {
        binding.sportsRetryButton.setOnClickListener { viewModel.retry() }
        observeEpgReadiness()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.startLiveUpdates()
                try {
                    viewModel.uiState.collect { state -> renderState(state) }
                } finally {
                    viewModel.stopLiveUpdates()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::viewModel.isInitialized) {
            viewModel.refreshIfStale()
        }
    }

    private fun focusMenu() {
        (activity as? TvMainActivity)?.focusRailMenu()
    }

    /** El contenido desapareció con el foco dentro de la lista: que pase al mensaje, no al aire. */
    private fun focusMessageIf(hadFocusInList: Boolean) {
        if (hadFocusInList) binding.sportsMessage.post { bindingOrNull?.sportsMessage?.requestFocus() }
    }

    private fun renderState(state: SportsUiState) {
        val hadFocusInList = binding.rvSports.hasFocus()
        val retryWasFocused = binding.sportsRetryButton.hasFocus()
        binding.sportsRetryButton.visibility = View.GONE
        binding.sportsMessage.isFocusable = true
        if (!state.isEnabled) {
            binding.rvSports.visibility = View.GONE
            binding.sportsLoading.visibility = View.GONE
            binding.sportsMessage.visibility = View.VISIBLE
            binding.sportsMessage.setText(
                if (state.countryUnavailable || state.noEvents) {
                    R.string.sports_unavailable_in_country
                } else {
                    R.string.sports_disabled
                }
            )
            focusMessageIf(hadFocusInList)
            return
        }

        val hasContent = state.loadedSections.isNotEmpty() ||
            state.liveEvents.isNotEmpty() ||
            state.featuredEvents.isNotEmpty() ||
            state.todayEvents.isNotEmpty() ||
            state.tomorrowEvents.isNotEmpty() ||
            state.moreEvents.isNotEmpty() ||
            state.channelSliderItems.isNotEmpty()

        if (state.isLoading && !hasContent) {
            binding.sportsLoading.visibility = View.VISIBLE
            binding.rvSports.visibility = View.GONE
            binding.sportsMessage.visibility = View.GONE
            return
        }
        binding.sportsLoading.visibility = View.GONE

        if (state.errorMessage != null && !hasContent) {
            binding.rvSports.visibility = View.GONE
            // Fallo de carga (API caída o respuesta inválida): aviso limpio + "Reintentar".
            binding.sportsMessage.visibility = View.VISIBLE
            binding.sportsMessage.setText(R.string.sports_load_error)
            binding.sportsMessage.isFocusable = false // el foco es del botón Reintentar
            binding.sportsRetryButton.visibility = View.VISIBLE
            // Solo si el foco estaba ya aquí (no se le quita al menú lateral).
            if (hadFocusInList || retryWasFocused) {
                binding.sportsRetryButton.post { bindingOrNull?.sportsRetryButton?.requestFocus() }
            }
            return
        }

        if (!hasContent) {
            binding.rvSports.visibility = View.GONE
            binding.sportsMessage.visibility = View.VISIBLE
            binding.sportsMessage.setText(R.string.sports_no_content_tv)
            focusMessageIf(hadFocusInList)
            return
        }

        binding.sportsMessage.visibility = View.GONE
        binding.rvSports.visibility = View.VISIBLE
        sectionAdapter?.submitSections(buildSections(state))
    }

    private fun buildSections(state: SportsUiState): List<TvSportsSection> = buildList {
        if (state.hasSection(SportsContentSection.SLIDER) && state.channelSliderItems.isNotEmpty()) {
            add(TvSportsSection.ChannelSliderRow(syncChannelSlider(state.channelSliderItems)))
        }
        // "Ahora en directo" y "Destacados" se muestran SIEMPRE que su sección esté cargada, aunque
        // estén vacías (panel "No hay eventos disponibles"): misma composición que móvil
        // (SportsFragment.renderLiveSection / renderFeaturedSection).
        if (state.hasSection(SportsContentSection.LIVE)) {
            add(
                TvSportsSection.EventRow(
                    title = getString(R.string.sports_live_title),
                    events = state.liveEvents,
                    seeMoreFilter = SportsListFilter.LIVE,
                    notice = getString(R.string.sports_live_schedule_notice)
                )
            )
        }
        if (state.hasSection(SportsContentSection.FEATURED)) {
            add(
                TvSportsSection.EventRow(
                    title = getString(R.string.sports_featured_title),
                    events = state.featuredEvents,
                    seeMoreFilter = SportsListFilter.FEATURED
                )
            )
        }
        if (state.hasSection(SportsContentSection.TOURNAMENT_CARDS) && state.tournamentCards.isNotEmpty()) {
            add(
                TvSportsSection.CardRow(
                    title = getString(R.string.sports_tournaments_title),
                    items = state.tournamentCards,
                    filter = SportsListFilter.TOURNAMENT
                )
            )
        }
        if (state.hasSection(SportsContentSection.SPORT_CARDS) && state.sportCards.isNotEmpty()) {
            add(
                TvSportsSection.CardRow(
                    title = getString(R.string.sports_sports_title),
                    items = state.sportCards,
                    filter = SportsListFilter.SPORT
                )
            )
        }
        if (state.hasSection(SportsContentSection.TODAY) && state.todayEvents.isNotEmpty()) {
            add(
                TvSportsSection.EventRow(
                    title = getString(R.string.sports_today_title),
                    events = state.todayEvents,
                    seeMoreFilter = SportsListFilter.TODAY
                )
            )
        }
        if (state.hasSection(SportsContentSection.TOMORROW) && state.tomorrowEvents.isNotEmpty()) {
            add(
                TvSportsSection.EventRow(
                    title = getString(R.string.sports_tomorrow_title),
                    events = state.tomorrowEvents,
                    seeMoreFilter = SportsListFilter.TOMORROW
                )
            )
        }
        if (state.hasSection(SportsContentSection.MORE) && state.moreEvents.isNotEmpty()) {
            add(
                TvSportsSection.EventRow(
                    title = getString(R.string.sports_more_events_title),
                    events = state.moreEvents,
                    seeMoreFilter = SportsListFilter.MORE
                )
            )
        }
    }

    /**
     * Guía de cada canal deportivo ("ahora"/"después"), con la MISMA lógica que el slider de
     * canales de Inicio ([TvHomeFragment]): las tarjetas se pintan en cuanto hay canales y el EPG
     * se resuelve aparte, por tandas, sustituyendo cada tramo in situ. El estado de Deportes
     * ([SportsUiState.channelSliderItems]) trae los canales SIN programación y se re-emite a
     * menudo, así que la fila se alimenta de [sliderItems] (la última versión ya enriquecida)
     * mientras el conjunto de canales no cambie -- si no, cada emisión borraría la guía.
     */
    private fun syncChannelSlider(stateItems: List<HomeSliderItem>): List<HomeSliderItem> {
        val keys = stateItems.map { it.channelId }
        if (keys != sliderKeys) {
            sliderKeys = keys
            sliderItems = stateItems
            sliderEntries = emptyList()
            loadChannelSliderEpg()
        }
        return sliderItems
    }

    private fun loadChannelSliderEpg() {
        sliderEpgJob?.cancel()
        val generation = ++sliderGeneration
        val keys = sliderKeys
        if (keys.isEmpty()) return
        val repository = requireAppContainer().sportsChannelsRepository
        sliderEpgJob = viewLifecycleOwner.lifecycleScope.launch {
            if (sliderEntries.isEmpty()) {
                val page = repository.peekSliderPage()
                    ?.takeIf { cached -> cached.items.map { it.channelId } == keys }
                    ?: runCatching { repository.loadSliderPage() }.getOrNull()
                // Las entradas se cruzan con las tarjetas POR ÍNDICE: si no es la misma lista de
                // canales, mejor sin guía que con la guía de otro canal.
                if (page == null || page.items.map { it.channelId } != keys) return@launch
                if (generation != sliderGeneration) return@launch
                sliderEntries = page.entries
            }
            var start = 0
            sliderEntries.chunked(HomeLiveRepository.SLIDER_PAGE_SIZE).forEach { chunk ->
                val chunkStart = start
                start += chunk.size
                val enriched = runCatching { repository.enrichSliderEntries(chunk) }
                    .getOrDefault(emptyList())
                if (!isAdded || generation != sliderGeneration) return@launch
                if (enriched.isEmpty()) return@forEach
                sliderItems = sliderItems.toMutableList().also { list ->
                    enriched.forEachIndexed { i, item ->
                        val pos = chunkStart + i
                        if (pos < list.size) list[pos] = item
                    }
                }
                sectionAdapter?.updateChannelRange(chunkStart, enriched)
            }
        }
    }

    /** Igual que [TvHomeFragment]: si la EPG termina de indexarse DESPUÉS de pintar el slider, la
     * primera resolución no encontró nada; al cambiar la revisión del índice se repite. */
    private fun observeEpgReadiness() {
        val tvEpgService = requireAppContainer().tvEpgService
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var baseline: Long? = null
                tvEpgService.indexRevisions.collect { revision ->
                    val previous = baseline
                    baseline = revision
                    // La primera emisión es el valor ya vigente, no un cambio real.
                    if (previous != null) loadChannelSliderEpg()
                }
            }
        }
    }

    private fun openSeeMore(section: TvSportsSection.EventRow) {
        startActivity(
            TvSportsMoreIntent.create(
                context = requireContext(),
                filter = section.seeMoreFilter,
                title = section.title,
                filterValue = section.seeMoreFilterValue
            )
        )
    }

    /** «Más» de Torneos / Deportes: rejilla con todas las tarjetas de esa fila. */
    private fun openSeeMoreCards(section: TvSportsSection.CardRow) {
        startActivity(
            TvSportsMoreIntent.createForCards(
                context = requireContext(),
                title = section.title,
                cards = section.items
            )
        )
    }

    private fun openCardEventsList(item: SportsCardItem) {
        val filter = if (item.type == "torneo") SportsListFilter.TOURNAMENT else SportsListFilter.SPORT
        startActivity(
            TvSportsMoreIntent.create(
                context = requireContext(),
                filter = filter,
                title = item.text,
                filterValue = item.value
            )
        )
    }

    private fun playSportsChannel(item: HomeSliderItem) {
        if (item.isPlaceholder) return
        val url = item.streamUrl?.trim().orEmpty()
        if (url.isBlank()) {
            Toast.makeText(requireContext(), R.string.tv_playback_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val channel = PlayerChannelItem.fromHomeSlider(item) ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val playerChannels = requireAppContainer().sportsChannelsRepository.loadPlayerChannels()
            val resolvedChannels = playerChannels.ifEmpty { listOf(channel) }
            val channelIndex = resolvedChannels.indexOfFirst {
                (channel.channelId.isNotBlank() && it.channelId == channel.channelId) ||
                    it.streamUrl == channel.streamUrl
            }.coerceAtLeast(0)
            PlaybackLauncher.launchLive(
                context = requireActivity(),
                url = url,
                title = channel.title,
                channel = channel
            ) {
                PlayerIntent.fromChannel(
                    context = requireContext(),
                    channel = resolvedChannels.getOrElse(channelIndex) { channel },
                    channels = resolvedChannels,
                    isLive = true,
                    zapScope = ZapChannelScope.PROVIDED_LIST,
                    channelListSection = getString(R.string.sports_channels_category)
                )
            }
        }
    }

    override fun onDestroyView() {
        sectionAdapter = null
        // La vista nueva debe volver a pedir la guía del slider (el job muere con esta vista).
        sliderEpgJob?.cancel()
        sliderKeys = emptyList()
        sliderItems = emptyList()
        sliderEntries = emptyList()
        super.onDestroyView()
    }

    /**
     * ATRÁS en Deportes: primero vuelve a la posición de inicio (primera tarjeta de la primera
     * fila, lista arriba del todo) y SOLO desde ahí la siguiente pulsación pasa al menú.
     *
     * "Estar en el inicio" se decide por DÓNDE está el foco, no por el desplazamiento en píxeles:
     * antes se miraba `computeVerticalScrollOffset() != 0`, que tras volver arriba podía quedarse
     * en unos pocos píxeles (la separación entre filas), así que hacía falta pulsar ATRÁS de más;
     * y el foco se pedía con un `post` a secas, antes de que la fila 0 estuviera dibujada: si no
     * existía aún no se enfocaba nada y RecyclerView recolocaba el foco en otra tarjeta
     * cualquiera (muy visible viniendo desde Torneos/Deportes).
     */
    override fun canHandleBack(): Boolean =
        binding.rvSports.isVisible && !isFocusAtStart()

    override fun handleBack(): Boolean {
        if (!canHandleBack()) return false
        val recyclerView = binding.rvSports
        recyclerView.stopScroll()
        (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
        // Reintenta hasta que la fila 0 y su primera tarjeta existan (ver TvDpadNavigation).
        TvDpadNavigation.focusFirstCardInContentRow(recyclerView, rowPosition = 0)
        return true
    }

    private fun isFocusAtStart(): Boolean {
        val recyclerView = binding.rvSports
        // Foco fuera de la lista (p. ej. en el rail): no hay nada que deshacer aquí.
        val focused = recyclerView.findFocus() ?: return true
        val rowView = recyclerView.findContainingItemView(focused) ?: return true
        if (recyclerView.getChildAdapterPosition(rowView) != 0) return false
        val rowRecycler = rowView.findViewById<RecyclerView>(R.id.rowRecycler) ?: return true
        val card = rowRecycler.findContainingItemView(focused) ?: return true
        return rowRecycler.getChildAdapterPosition(card) <= 0
    }
}
