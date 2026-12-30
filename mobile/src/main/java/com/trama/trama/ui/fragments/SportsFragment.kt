package com.trama.trama.ui.fragments

import com.trama.trama.ui.common.TopBarScrim
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.data.model.sports.SportsContentSection
import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.databinding.FragmentSportsBinding
import com.trama.trama.databinding.FragmentSportsEventsListBinding
import com.trama.trama.ui.common.DelayedLoadingIndicator
import com.trama.trama.ui.common.FastPagerSnapHelper
import com.trama.trama.ui.common.NestedScrollTouchHelper
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.content.adapter.SportsCardAdapter
import com.trama.trama.ui.content.adapter.SportsEventAdapter
import com.trama.trama.ui.content.model.SportsCardItem
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.home.adapter.HomeSliderAdapter
import com.trama.trama.ui.home.model.HomeSliderItem
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem
import com.trama.trama.ui.sports.SportsCountryNotifier
import com.trama.trama.ui.sports.SportsSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SportsFragment : BaseFragment<FragmentSportsBinding>(FragmentSportsBinding::inflate),
    BackNavigationConsumer {

    private val reminderManager by lazy {
        TramaApplication.from(requireContext().applicationContext).container.reminderManager
    }

    private lateinit var viewModel: SportsViewModel
    private var loadingIndicator: DelayedLoadingIndicator? = null
    private var channelSliderAdapter: HomeSliderAdapter? = null
    private var liveEventsAdapter: SportsEventAdapter? = null
    private var featuredEventsAdapter: SportsEventAdapter? = null
    private var todayEventsAdapter: SportsEventAdapter? = null
    private var tomorrowEventsAdapter: SportsEventAdapter? = null
    private var moreEventsAdapter: SportsEventAdapter? = null
    private var tournamentCardsAdapter: SportsCardAdapter? = null
    private var sportCardsAdapter: SportsCardAdapter? = null
    private val sportsChannelEntries = mutableListOf<TvGuideChannelEntry>()
    private var sportsSliderScrollListenerAttached = false
    private var lastChannelSliderKeys: List<String?> = emptyList()
    private var sportsSliderEntriesJob: Job? = null
    private var isLiveScheduleNoticeExpanded = false
    private var sportCardsSnapHelper: FastPagerSnapHelper? = null
    private var tournamentSnapHelper: FastPagerSnapHelper? = null

    override fun initComponents() {
        TopBarScrim.bind(this, binding.sportsContent)
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.sportsViewModelFactory()
        )[SportsViewModel::class.java]

        loadingIndicator = DelayedLoadingIndicator(binding.sportsLoading).also {
            it.attach(viewLifecycleOwner.lifecycleScope)
        }

        binding.headerLive.sectionTitle.setText(R.string.sports_live_title)
        binding.headerLive.liveTitleToggleArea.setOnClickListener { toggleLiveScheduleNotice() }
        binding.headerFeatured.sectionTitle.setText(R.string.sports_featured_title)
        binding.headerTournaments.sectionTitle.setText(R.string.sports_tournaments_title)
        binding.headerSports.sectionTitle.setText(R.string.sports_sports_title)
        binding.headerToday.sectionTitle.setText(R.string.sports_today_title)
        binding.headerTomorrow.sectionTitle.setText(R.string.sports_tomorrow_title)
        binding.headerMoreEvents.sectionTitle.setText(R.string.sports_more_events_title)

        binding.sportsDisabledBanner.setMessage(getString(R.string.sports_disabled))

        setupRecyclerLayouts()
        setupSeeMoreListeners()
        ensureAdapters()

        childFragmentManager.addOnBackStackChangedListener {
            binding.sportsListContainer.visibility =
                if (childFragmentManager.backStackEntryCount > 0) View.VISIBLE else View.GONE
        }
    }

    override fun initUi() {
        if (!SportsCountryNotifier.isSportsAvailable()) {
            renderState(SportsCountryNotifier.blockedUiState())
            return
        }
        SportsSession.get()
            ?.takeIf {
                it.isEnabled &&
                    !it.countryUnavailable &&
                    (SportsSession.hasVisibleContent() || it.loadedSections.isNotEmpty())
            }
            ?.let { cached ->
                renderState(cached.copy(isLoading = false))
            }
    }

    override fun initListeners() {
        binding.sportsRetryButton.setOnClickListener { viewModel.retry() }
        viewLifecycleOwner.lifecycleScope.launch {
            requireAppContainer().myListRepository.changes().collect {
                refreshSportsReminderButtons()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.startLiveUpdates()
                try {
                    viewModel.uiState.collect { state ->
                        renderState(state)
                    }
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

    private fun ensureAdapters() {
        if (channelSliderAdapter == null) {
            channelSliderAdapter = HomeSliderAdapter(onChannelClick = ::playSportsChannel)
            binding.channelsSlider.adapter = channelSliderAdapter
        }
        attachSportsSliderScrollListener()
        if (liveEventsAdapter == null) {
            liveEventsAdapter = sportsAdapter(emptyList())
            binding.eventsRecyclerView.adapter = liveEventsAdapter
        }
        if (featuredEventsAdapter == null) {
            featuredEventsAdapter = sportsAdapter(emptyList())
            binding.eventsRecyclerView2.adapter = featuredEventsAdapter
        }
        if (tournamentCardsAdapter == null) {
            tournamentCardsAdapter = sportsCardAdapter(emptyList()) { item ->
                openEventsList(SportsListFilter.TOURNAMENT, item.text, item.value)
            }
            binding.sliderTorneo.adapter = tournamentCardsAdapter
        }
        if (sportCardsAdapter == null) {
            sportCardsAdapter = sportsCardAdapter(emptyList()) { item ->
                openEventsList(SportsListFilter.SPORT, item.text, item.value)
            }
            binding.sliderDeporte.adapter = sportCardsAdapter
        }
        if (todayEventsAdapter == null) {
            todayEventsAdapter = sportsAdapter(emptyList())
            binding.eventsRecyclerView3.adapter = todayEventsAdapter
        }
        if (tomorrowEventsAdapter == null) {
            tomorrowEventsAdapter = sportsAdapter(emptyList())
            binding.eventsRecyclerView4.adapter = tomorrowEventsAdapter
        }
        if (moreEventsAdapter == null) {
            moreEventsAdapter = sportsAdapter(emptyList())
            binding.eventsRecyclerView5.adapter = moreEventsAdapter
        }
    }

    private fun setupRecyclerLayouts() {
        listOf(
            binding.channelsSlider,
            binding.eventsRecyclerView,
            binding.eventsRecyclerView2,
            binding.eventsRecyclerView3,
            binding.eventsRecyclerView4,
            binding.eventsRecyclerView5
        ).forEach { recyclerView ->
            recyclerView.layoutManager =
                LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        }
        setupSportsCardSliders()
    }

    private fun setupSportsCardSliders() {
        if (tournamentSnapHelper == null) {
            tournamentSnapHelper = FastPagerSnapHelper().also {
                it.attachToRecyclerView(binding.sliderTorneo)
            }
            sportCardsSnapHelper = FastPagerSnapHelper().also {
                it.attachToRecyclerView(binding.sliderDeporte)
            }
        }
        listOf(binding.sliderTorneo, binding.sliderDeporte).forEach { recyclerView ->
            recyclerView.layoutManager =
                LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            recyclerView.isNestedScrollingEnabled = false
            recyclerView.clipToPadding = false
            NestedScrollTouchHelper.disambiguateHorizontalScroll(recyclerView)
        }
    }

    private fun setupSeeMoreListeners() {
        binding.headerLive.sectionSeeMore.setOnClickListener {
            openEventsList(SportsListFilter.LIVE, getString(R.string.sports_live_title))
        }
        binding.headerFeatured.sectionSeeMore.setOnClickListener {
            openEventsList(SportsListFilter.FEATURED, getString(R.string.sports_featured_title))
        }
        binding.headerToday.sectionSeeMore.setOnClickListener {
            openEventsList(SportsListFilter.TODAY, getString(R.string.sports_today_title))
        }
        binding.headerTomorrow.sectionSeeMore.setOnClickListener {
            openEventsList(SportsListFilter.TOMORROW, getString(R.string.sports_tomorrow_title))
        }
        binding.headerMoreEvents.sectionSeeMore.setOnClickListener {
            openEventsList(SportsListFilter.MORE, getString(R.string.sports_more_events_title))
        }
    }

    private fun refreshSportsReminderButtons() {
        listOf(
            liveEventsAdapter,
            featuredEventsAdapter,
            todayEventsAdapter,
            tomorrowEventsAdapter,
            moreEventsAdapter
        ).forEach { adapter ->
            adapter?.refreshReminderButtons()
        }
    }

    private fun toggleLiveScheduleNotice() {
        isLiveScheduleNoticeExpanded = !isLiveScheduleNoticeExpanded
        binding.headerLive.liveScheduleNoticePanel.visibility =
            if (isLiveScheduleNoticeExpanded) View.VISIBLE else View.GONE
    }

    private fun renderState(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.isEnabled) {
            loadingIndicator?.hide()
            binding.sportsLoadingMoreFooter.root.visibility = View.GONE
            binding.sportsContent.visibility = View.GONE
            binding.sportsDisabledBanner.visibility = View.VISIBLE
            binding.sportsErrorBanner.visibility = View.GONE
            binding.sportsRetryButton.visibility = View.GONE
            binding.sportsDisabledBanner.setMessage(
                getString(
                    if (state.countryUnavailable || state.noEvents) {
                        R.string.sports_unavailable_in_country
                    } else {
                        R.string.sports_disabled
                    }
                )
            )
            return
        }

        binding.sportsDisabledBanner.visibility = View.GONE

        val hasContent = state.loadedSections.isNotEmpty() ||
            state.liveEvents.isNotEmpty() ||
            state.featuredEvents.isNotEmpty() ||
            state.todayEvents.isNotEmpty() ||
            state.tomorrowEvents.isNotEmpty() ||
            state.moreEvents.isNotEmpty() ||
            state.channelSliderItems.isNotEmpty()

        if (state.isLoading && !hasContent) {
            loadingIndicator?.show(viewLifecycleOwner.lifecycleScope)
            binding.sportsContent.visibility = View.GONE
            binding.sportsErrorBanner.visibility = View.GONE
        } else {
            loadingIndicator?.hide()
            binding.sportsContent.visibility = View.VISIBLE
        }

        if (!state.isLoading && state.errorMessage != null && !hasContent) {
            binding.sportsErrorBanner.visibility = View.VISIBLE
            binding.sportsErrorBanner.setMessage(getString(R.string.sports_load_error))
            binding.sportsRetryButton.visibility = View.VISIBLE
            binding.sportsContent.visibility = View.GONE
            return
        }

        binding.sportsErrorBanner.visibility = View.GONE
        binding.sportsRetryButton.visibility = View.GONE

        if (state.isLoading && !hasContent) return

        renderSliderSection(state)
        renderLiveSection(state)
        renderFeaturedSection(state)
        renderTournamentSection(state)
        renderSportCardsSection(state)
        renderTodaySection(state)
        renderTomorrowSection(state)
        renderMoreEventsSection(state)
        renderBottomLoading(state)
    }

    private fun renderBottomLoading(state: com.trama.trama.data.model.sports.SportsUiState) {
        val show = state.isLoadingMore &&
            state.isEnabled &&
            state.loadedSections.isNotEmpty()
        binding.sportsLoadingMoreFooter.root.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            binding.sportsLoadingMoreFooter.categorySectionsLoadingDots.ensureAnimationRunning()
        }
    }

    private fun renderSliderSection(state: com.trama.trama.data.model.sports.SportsUiState) {
        val loaded = state.hasSection(SportsContentSection.SLIDER)
        val hasChannels = loaded && state.channelSliderItems.isNotEmpty()
        binding.sportsChannelsTitle.visibility = if (hasChannels) View.VISIBLE else View.GONE
        binding.channelsSlider.visibility = if (hasChannels) View.VISIBLE else View.GONE
        if (hasChannels) {
            bindChannelSlider(state.channelSliderItems)
        }
    }

    private fun renderLiveSection(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.hasSection(SportsContentSection.LIVE)) {
            binding.headerLive.root.visibility = View.GONE
            binding.eventsRecyclerView.visibility = View.GONE
            binding.liveEmptyMessage.root.visibility = View.GONE
            isLiveScheduleNoticeExpanded = false
            binding.headerLive.liveScheduleNoticePanel.visibility = View.GONE
            return
        }
        liveEventsAdapter?.submitEvents(state.liveEvents)
        val hasLiveEvents = state.liveEvents.isNotEmpty()
        binding.headerLive.root.visibility = View.VISIBLE
        binding.headerLive.liveScheduleNoticePanel.visibility =
            if (isLiveScheduleNoticeExpanded) View.VISIBLE else View.GONE
        binding.eventsRecyclerView.visibility = if (hasLiveEvents) View.VISIBLE else View.GONE
        binding.liveEmptyMessage.root.visibility = if (hasLiveEvents) View.GONE else View.VISIBLE
        binding.headerLive.sectionSeeMore.visibility = if (hasLiveEvents) View.VISIBLE else View.GONE
        binding.headerLive.sectionSeeMoreSeparator.visibility =
            if (hasLiveEvents) View.VISIBLE else View.GONE
    }

    private fun renderFeaturedSection(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.hasSection(SportsContentSection.FEATURED)) {
            binding.headerFeatured.root.visibility = View.GONE
            binding.eventsRecyclerView2.visibility = View.GONE
            binding.featuredEmptyMessage.root.visibility = View.GONE
            return
        }
        featuredEventsAdapter?.submitEvents(state.featuredEvents)
        val hasFeaturedEvents = state.featuredEvents.isNotEmpty()
        binding.headerFeatured.root.visibility = View.VISIBLE
        binding.eventsRecyclerView2.visibility = if (hasFeaturedEvents) View.VISIBLE else View.GONE
        binding.featuredEmptyMessage.root.visibility = if (hasFeaturedEvents) View.GONE else View.VISIBLE
        binding.headerFeatured.sectionSeeMore.visibility = if (hasFeaturedEvents) View.VISIBLE else View.GONE
        binding.headerFeatured.sectionSeeMoreSeparator.visibility =
            if (hasFeaturedEvents) View.VISIBLE else View.GONE
    }

    private fun renderTournamentSection(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.hasSection(SportsContentSection.TOURNAMENT_CARDS)) {
            binding.headerTournaments.root.visibility = View.GONE
            binding.sliderTorneo.visibility = View.GONE
            return
        }
        tournamentCardsAdapter?.submitItems(state.tournamentCards)
        val visible = state.tournamentCards.isNotEmpty()
        binding.headerTournaments.root.visibility = if (visible) View.VISIBLE else View.GONE
        binding.sliderTorneo.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun renderSportCardsSection(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.hasSection(SportsContentSection.SPORT_CARDS)) {
            binding.headerSports.root.visibility = View.GONE
            binding.sliderDeporte.visibility = View.GONE
            return
        }
        sportCardsAdapter?.submitItems(state.sportCards)
        val visible = state.sportCards.isNotEmpty()
        binding.headerSports.root.visibility = if (visible) View.VISIBLE else View.GONE
        binding.sliderDeporte.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun renderTodaySection(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.hasSection(SportsContentSection.TODAY)) {
            binding.headerToday.root.visibility = View.GONE
            binding.eventsRecyclerView3.visibility = View.GONE
            return
        }
        todayEventsAdapter?.submitEvents(state.todayEvents)
        binding.headerToday.root.visibility =
            if (state.todayEvents.isEmpty()) View.GONE else View.VISIBLE
        binding.eventsRecyclerView3.visibility =
            if (state.todayEvents.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderTomorrowSection(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.hasSection(SportsContentSection.TOMORROW)) {
            binding.headerTomorrow.root.visibility = View.GONE
            binding.eventsRecyclerView4.visibility = View.GONE
            return
        }
        tomorrowEventsAdapter?.submitEvents(state.tomorrowEvents)
        binding.headerTomorrow.root.visibility =
            if (state.tomorrowEvents.isEmpty()) View.GONE else View.VISIBLE
        binding.eventsRecyclerView4.visibility =
            if (state.tomorrowEvents.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderMoreEventsSection(state: com.trama.trama.data.model.sports.SportsUiState) {
        if (!state.hasSection(SportsContentSection.MORE)) {
            binding.headerMoreEvents.root.visibility = View.GONE
            binding.eventsRecyclerView5.visibility = View.GONE
            return
        }
        moreEventsAdapter?.submitEvents(state.moreEvents)
        binding.headerMoreEvents.root.visibility =
            if (state.moreEvents.isEmpty()) View.GONE else View.VISIBLE
        binding.eventsRecyclerView5.visibility =
            if (state.moreEvents.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun bindChannelSlider(items: List<HomeSliderItem>) {
        // Igual que en Inicio (HomeFragment.resumeLiveSliderOnReturn): si el slider ya tiene
        // contenido real para este mismo conjunto de canales, no se vuelve a mandar la lista ni a
        // relanzar la resolución de entradas/enriquecido EPG. Antes se comparaba también
        // `sportsChannelEntries.size == items.size`, pero esa lista se rellena de forma asíncrona
        // (más abajo) — si dos renders de estado llegaban mientras aún se estaba rellenando, la
        // comparación fallaba aunque los canales fueran los mismos, disparando un
        // `submitItems()` completo (con la programación ya cargada descartada) y una segunda
        // resolución de entradas en paralelo con la primera, pisándose entre sí.
        val keys = items.map { it.channelId }
        if (channelSliderAdapter?.hasRealContent() == true && keys == lastChannelSliderKeys) {
            return
        }
        channelSliderAdapter?.submitItems(items)
        lastChannelSliderKeys = keys

        sportsSliderEntriesJob?.cancel()
        val cachedPage = requireAppContainer().sportsChannelsRepository.peekSliderPage()
        if (cachedPage != null && cachedPage.items.map { it.channelId } == keys) {
            sportsChannelEntries.clear()
            sportsChannelEntries.addAll(cachedPage.entries)
            scheduleSportsSliderEpgEnrich()
            return
        }

        sportsSliderEntriesJob = viewLifecycleOwner.lifecycleScope.launch {
            val page = requireAppContainer().sportsChannelsRepository.loadSliderPage()
            sportsChannelEntries.clear()
            sportsChannelEntries.addAll(page.entries)
            scheduleSportsSliderEpgEnrich()
        }
    }

    private fun scheduleSportsSliderEpgEnrich() {
        binding.channelsSlider.post {
            enrichVisibleSportsSliderItems(binding.channelsSlider)
        }
    }

    private fun attachSportsSliderScrollListener() {
        if (sportsSliderScrollListenerAttached) return
        sportsSliderScrollListenerAttached = true
        binding.channelsSlider.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    enrichVisibleSportsSliderItems(recyclerView)
                }
            }
        })
    }

    private fun enrichVisibleSportsSliderItems(recyclerView: RecyclerView) {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return
        enrichSportsSliderAsync(fromIndex = first, count = last - first + 1)
    }

    private fun enrichSportsSliderAsync(fromIndex: Int, count: Int) {
        if (count <= 0 || !isAdded) return
        val endIndex = minOf(fromIndex + count, sportsChannelEntries.size)
        if (fromIndex >= endIndex) return

        val pendingIndices = (fromIndex until endIndex).filter { index ->
            channelSliderAdapter?.itemAt(index)?.epgLoaded != true
        }
        if (pendingIndices.isEmpty()) return

        val entriesToEnrich = pendingIndices.map { sportsChannelEntries[it] }
        viewLifecycleOwner.lifecycleScope.launch {
            val enriched = runCatching {
                requireAppContainer().sportsChannelsRepository.enrichSliderEntries(entriesToEnrich)
            }.getOrDefault(emptyList())
            if (!isAdded || enriched.isEmpty()) return@launch
            pendingIndices.forEachIndexed { enrichIndex, adapterIndex ->
                val item = enriched.getOrNull(enrichIndex) ?: return@forEachIndexed
                channelSliderAdapter?.updateItems(listOf(item), adapterIndex)
            }
        }
    }

    private fun sportsAdapter(events: List<SportsEvent>) =
        SportsEventAdapter(events, reminderManager, viewLifecycleOwner.lifecycleScope)

    private fun sportsCardAdapter(
        items: List<SportsCardItem>,
        onClick: (SportsCardItem) -> Unit
    ) = SportsCardAdapter(requireContext(), items, onClick)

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

    private fun openEventsList(filter: SportsListFilter, title: String, filterValue: String? = null) {
        childFragmentManager.beginTransaction()
            .replace(
                binding.sportsListContainer.id,
                SportsEventsListFragment.newInstance(filter, title, filterValue)
            )
            .addToBackStack(LIST_BACK_STACK)
            .commit()
        binding.sportsListContainer.visibility = View.VISIBLE
    }

    override fun canHandleBack(): Boolean =
        childFragmentManager.backStackEntryCount > 0

    override fun handleBack(): Boolean = closeEventsListIfOpen()

    fun closeEventsListIfOpen(): Boolean {
        if (childFragmentManager.backStackEntryCount == 0) return false
        childFragmentManager.popBackStack()
        binding.sportsListContainer.visibility = View.GONE
        return true
    }

    companion object {
        private const val LIST_BACK_STACK = "sports_events_list"
    }
}

class SportsEventsListFragment :
    BaseFragment<FragmentSportsEventsListBinding>(FragmentSportsEventsListBinding::inflate) {

    private val reminderManager by lazy {
        TramaApplication.from(requireContext().applicationContext).container.reminderManager
    }

    private var loadingIndicator: DelayedLoadingIndicator? = null

    override fun initComponents() {
        val filterName = requireArguments().getString(ARG_FILTER) ?: SportsListFilter.TODAY.name
        val filter = SportsListFilter.valueOf(filterName)
        val filterValue = requireArguments().getString(ARG_FILTER_VALUE)
        val title = requireArguments().getString(ARG_TITLE).orEmpty()

        binding.titleEventsList.text = title
        binding.btnBackEventsList.setOnClickListener {
            (parentFragment as? SportsFragment)?.closeEventsListIfOpen()
        }

        binding.eventsListRecyclerView.layoutManager = LinearLayoutManager(requireContext())

        loadingIndicator = DelayedLoadingIndicator(binding.eventsListLoading).also {
            it.attach(viewLifecycleOwner.lifecycleScope)
        }

        val sportsRepository = requireAppContainer().sportsRepository
        viewLifecycleOwner.lifecycleScope.launch {
            loadingIndicator?.show(viewLifecycleOwner.lifecycleScope)
            binding.eventsListRecyclerView.visibility = View.GONE
            try {
                val events = sportsRepository.loadFilteredEvents(filter, filterValue)
                binding.eventsListRecyclerView.adapter =
                    SportsEventAdapter(events, reminderManager, viewLifecycleOwner.lifecycleScope)
                binding.eventsListRecyclerView.visibility = View.VISIBLE
            } finally {
                loadingIndicator?.hide()
            }
        }
    }

    override fun onDestroyView() {
        loadingIndicator?.cancel()
        loadingIndicator = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_FILTER = "filter"
        private const val ARG_FILTER_VALUE = "filter_value"
        private const val ARG_TITLE = "title"

        fun newInstance(
            filter: SportsListFilter,
            title: String,
            filterValue: String? = null
        ): SportsEventsListFragment = SportsEventsListFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_FILTER, filter.name)
                putString(ARG_TITLE, title)
                putString(ARG_FILTER_VALUE, filterValue)
            }
        }
    }
}
