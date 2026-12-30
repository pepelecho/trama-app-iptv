package com.trama.trama.ui.fragments

import android.text.Editable
import android.text.TextWatcher
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.databinding.FragmentSearchBinding
import com.trama.trama.ui.catalog.adapter.CatalogGridAdapter
import com.trama.trama.ui.common.DelayedLoadingIndicator
import com.trama.trama.ui.common.HorizontalRecyclerViewHelper
import com.trama.trama.ui.common.adapter.ExpandableScheduleAdapter
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.content.Trama4DemoData
import com.trama.trama.ui.content.adapter.ProgramAdapter
import com.trama.trama.ui.content.adapter.SportsEventAdapter
import com.trama.trama.ui.home.adapter.HomePosterAdapter
import com.trama.trama.ui.search.SearchRecommendationsProvider
import com.trama.trama.ui.search.SearchResults
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SearchFragment : BaseFragment<FragmentSearchBinding>(FragmentSearchBinding::inflate) {

    private lateinit var viewModel: SearchViewModel
    private var loadingIndicator: DelayedLoadingIndicator? = null
    private lateinit var moviesAdapter: HomePosterAdapter
    private lateinit var seriesAdapter: HomePosterAdapter
    private lateinit var programsAdapter: ProgramAdapter
    private lateinit var sportsAdapter: SportsEventAdapter
    private lateinit var recommendationsAdapter: CatalogGridAdapter
    private lateinit var recommendationsProvider: SearchRecommendationsProvider
    private var recommendationsJob: Job? = null

    override fun initComponents() {
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.searchViewModelFactory()
        )[SearchViewModel::class.java]

        loadingIndicator = DelayedLoadingIndicator(binding.searchLoading).also {
            it.attach(viewLifecycleOwner.lifecycleScope)
        }

        binding.searchEmptyState.emptySectionMessage.setText(R.string.search_no_results)

        setRandomPlaceholder()

        binding.searchInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && binding.searchInput.text.isNullOrEmpty()) {
                setRandomPlaceholder()
            }
        }
        binding.searchInput.setOnClickListener {
            if (binding.searchInput.text.isNullOrEmpty()) {
                binding.searchInput.hint = ""
            }
        }

        binding.matchesMovies.layoutManager = horizontalLayoutManager()
        binding.matchesSeries.layoutManager = horizontalLayoutManager()
        HorizontalRecyclerViewHelper.prepare(binding.matchesMovies)
        HorizontalRecyclerViewHelper.prepare(binding.matchesSeries)
        binding.programsList.layoutManager = LinearLayoutManager(requireContext())
        binding.sportsList.layoutManager = LinearLayoutManager(requireContext())
        // Mismo diseño de tarjeta/rejilla que CatalogMoreActivity (CatalogGridAdapter sobre
        // movie_item.xml, GridLayoutManager de 2 columnas) — sin su cabecera con flecha de
        // volver, que aquí no aplica.
        binding.recommendationsGrid.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.recommendationsGrid.itemAnimator = null

        moviesAdapter = HomePosterAdapter()
        seriesAdapter = HomePosterAdapter()
        recommendationsAdapter = CatalogGridAdapter()
        val appContainer = TramaApplication.from(requireContext()).container
        recommendationsProvider = SearchRecommendationsProvider(
            catalogRepository = appContainer.catalogRepository,
            homeTmdbRepository = appContainer.homeTmdbRepository
        )
        programsAdapter = ProgramAdapter(
            items = mutableListOf(),
            programActions = ExpandableScheduleAdapter.ProgramItemActions(
                reminderManager = appContainer.reminderManager,
                myListRepository = appContainer.myListRepository,
                scope = viewLifecycleOwner.lifecycleScope
            ),
            // Canal sin logo: mismo marcador que la guía y el reproductor, no el icono de error.
            missingLogoRes = R.drawable.image_not_found
        )
        sportsAdapter = SportsEventAdapter(
            events = emptyList(),
            reminderManager = appContainer.reminderManager,
            scope = viewLifecycleOwner.lifecycleScope
        )

        binding.matchesMovies.adapter = moviesAdapter
        binding.matchesSeries.adapter = seriesAdapter
        binding.recommendationsGrid.adapter = recommendationsAdapter
        binding.programsList.adapter = programsAdapter
        binding.sportsList.adapter = sportsAdapter

        hideResults()
    }

    override fun initListeners() {
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                viewModel.onQueryChanged(s?.toString().orEmpty())
            }
        })
    }

    override fun initUi() {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            runCatching { requireAppContainer().searchRepository.warmCaches() }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { renderResults(it) }
            }
        }
    }

    override fun onDestroyView() {
        recommendationsJob?.cancel()
        loadingIndicator?.cancel()
        loadingIndicator = null
        super.onDestroyView()
    }

    private fun renderResults(state: SearchResults) {
        if (!state.hasQuery) {
            hideResults()
            return
        }

        binding.sectionRecommendations.isVisible = false

        moviesAdapter.submitItems(state.movies)
        seriesAdapter.submitItems(state.series)
        programsAdapter.submitList(state.programs)
        sportsAdapter.submitEvents(state.sports)

        binding.sectionMovies.isVisible = state.movies.isNotEmpty()
        binding.sectionSeries.isVisible = state.series.isNotEmpty()
        binding.sectionPrograms.isVisible = state.programs.isNotEmpty()
        binding.sectionSports.isVisible = state.sports.isNotEmpty()
        binding.searchEmptyState.root.isVisible = state.isEmpty && !state.isSearching

        val hasContent = state.movies.isNotEmpty() ||
            state.series.isNotEmpty() ||
            state.programs.isNotEmpty() ||
            state.sports.isNotEmpty()

        if (state.isSearching && !hasContent) {
            loadingIndicator?.show(viewLifecycleOwner.lifecycleScope)
        } else {
            loadingIndicator?.cancel()
        }
    }

    /** Estado inicial (sin búsqueda activa): oculta resultados y muestra recomendaciones nuevas
     * — se llama tanto al entrar en la pantalla como al borrar una búsqueda ya escrita. */
    private fun hideResults() {
        binding.sectionMovies.isVisible = false
        binding.sectionSeries.isVisible = false
        binding.sectionPrograms.isVisible = false
        binding.sectionSports.isVisible = false
        binding.searchEmptyState.root.isVisible = false
        loadingIndicator?.cancel()
        showRecommendations()
    }

    /**
     * Refresca la sección de recomendaciones con una selección nueva. El pool de candidatos se
     * calcula como mucho una vez por visita a la pantalla ([SearchRecommendationsProvider]), así
     * que esto es barato — una reordenación en memoria, no una nueva consulta.
     */
    private fun showRecommendations() {
        binding.sectionRecommendations.isVisible = false
        recommendationsJob?.cancel()
        recommendationsJob = viewLifecycleOwner.lifecycleScope.launch {
            val items = runCatching { recommendationsProvider.recommendations(RECOMMENDATIONS_LIMIT) }
                .getOrDefault(emptyList())
            if (!isAdded) return@launch
            recommendationsAdapter.updateItems(items)
            binding.sectionRecommendations.isVisible = items.isNotEmpty()
        }
    }

    private fun setRandomPlaceholder() {
        val texts = Trama4DemoData.searchPlaceholderTexts
        binding.searchInput.hint = texts[Random.nextInt(texts.size)]
    }

    private fun horizontalLayoutManager() = LinearLayoutManager(
        requireContext(),
        LinearLayoutManager.HORIZONTAL,
        false
    )

    companion object {
        private const val RECOMMENDATIONS_LIMIT = 16
    }
}
