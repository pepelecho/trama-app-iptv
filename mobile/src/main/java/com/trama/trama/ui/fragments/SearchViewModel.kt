package com.trama.trama.ui.fragments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.repository.SearchRepository
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.data.search.SearchConstants
import com.trama.trama.data.search.SearchTextMatcher
import com.trama.trama.ui.home.model.HomePosterItem
import com.trama.trama.ui.search.SearchResults
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SearchViewModel(
    private val searchRepository: SearchRepository,
    private val watchHistoryRepository: WatchHistoryRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchResults.empty())
    val uiState: StateFlow<SearchResults> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var activeQuery: String = ""

    init {
        // Los resultados de búsqueda no traen progreso "en vivo": se fusiona una vez al
        // buscar (SearchRepository.searchMovies/searchSeries), pero si el usuario ve algo y
        // vuelve al buscador con la misma búsqueda en pantalla, la barra se quedaba con el
        // valor de cuando se pidió. Igual que Inicio/Cine/Series, se refresca solo con lo que
        // ya hay en pantalla (sourceItem + lookup en memoria), sin repetir la búsqueda entera.
        viewModelScope.launch {
            watchHistoryRepository.changes().collect { refreshProgress() }
        }
    }

    private fun refreshProgress() {
        _uiState.update { current ->
            current.copy(
                movies = current.movies.map(::withRefreshedProgress),
                series = current.series.map(::withRefreshedProgress)
            )
        }
    }

    private fun withRefreshedProgress(item: HomePosterItem): HomePosterItem {
        val source = item.sourceItem ?: return item
        val progress = watchHistoryRepository.playbackProgressFor(source)
        return if (progress == item.progress) item else item.copy(progress = progress)
    }

    fun onQueryChanged(query: String) {
        val trimmed = query.trim()
        activeQuery = trimmed

        searchJob?.cancel()

        if (trimmed.length < SearchTextMatcher.MIN_QUERY_LENGTH) {
            _uiState.value = SearchResults.empty(trimmed)
            return
        }

        _uiState.value = SearchResults.empty(trimmed).copy(isSearching = true)

        searchJob = viewModelScope.launch {
            try {
                delay(SearchConstants.DEBOUNCE_MS)
                if (trimmed != activeQuery) return@launch

                val catalogQuery = SearchTextMatcher.normalizeCatalogQuery(trimmed)
                val sportsQuery = SearchTextMatcher.normalizeSportsQuery(trimmed)
                val pendingSections = AtomicInteger(SECTION_COUNT)

                coroutineScope {
                    launchSection(trimmed, pendingSections) {
                        val movies = searchRepository.searchMovies(catalogQuery)
                        publishSection(trimmed, pendingSections) { copy(movies = movies) }
                    }
                    launchSection(trimmed, pendingSections) {
                        val series = searchRepository.searchSeries(catalogQuery)
                        publishSection(trimmed, pendingSections) { copy(series = series) }
                    }
                    launchSection(trimmed, pendingSections) {
                        val programs = searchRepository.searchPrograms(catalogQuery)
                        publishSection(trimmed, pendingSections) { copy(programs = programs) }
                    }
                    launchSection(trimmed, pendingSections) {
                        val sports = searchRepository.searchSports(sportsQuery)
                        publishSection(trimmed, pendingSections) { copy(sports = sports) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (trimmed == activeQuery) {
                    _uiState.update { current ->
                        if (current.query == trimmed) {
                            current.copy(isSearching = false)
                        } else {
                            current
                        }
                    }
                }
            } finally {
                finalizeSearchIfNeeded(trimmed)
            }
        }
    }

    private fun CoroutineScope.launchSection(
        query: String,
        pendingSections: AtomicInteger,
        block: suspend () -> Unit
    ) {
        launch {
            try {
                block()
            } catch (e: CancellationException) {
                completeSection(query, pendingSections)
                throw e
            } catch (e: Exception) {
                // Sin este log, un fallo real (p. ej. una excepción de Room al recorrer una
                // playlist enorme) se veía igual que "sin resultados" — imposible de distinguir.
                TramaLog.w(TAG, "Error en sección de búsqueda para \"$query\"", e)
                completeSection(query, pendingSections)
            }
        }
    }

    private fun completeSection(query: String, pendingSections: AtomicInteger) {
        publishSection(query, pendingSections) { this }
    }

    private fun publishSection(
        query: String,
        pendingSections: AtomicInteger,
        update: SearchResults.() -> SearchResults
    ) {
        _uiState.update { current ->
            if (current.query != query) return@update current
            val updated = current.update()
            if (pendingSections.decrementAndGet() == 0) {
                updated.copy(isSearching = false)
            } else {
                updated
            }
        }
    }

    private fun finalizeSearchIfNeeded(query: String) {
        _uiState.update { current ->
            if (current.query == query && current.isSearching) {
                current.copy(isSearching = false)
            } else {
                current
            }
        }
    }

    companion object {
        private const val TAG = "SearchViewModel"
        private const val SECTION_COUNT = 4
    }
}
