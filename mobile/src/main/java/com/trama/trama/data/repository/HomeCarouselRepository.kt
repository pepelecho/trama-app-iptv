package com.trama.trama.data.repository

import com.trama.trama.core.util.PerfTrace
import com.trama.trama.core.util.PlotSummaryFormatter
import com.trama.trama.core.util.TextFormatter
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.cache.HomeCarouselDailyCache
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.ui.catalog.CatalogLoadSupervisor
import com.trama.trama.ui.catalog.CatalogSession
import com.trama.trama.ui.home.model.HomeCarouselItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.random.Random

class HomeCarouselRepository(
    private val catalogRepository: CatalogRepository,
    private val detailRepository: CatalogDetailRepository,
    private val dailyCache: HomeCarouselDailyCache,
    /** Revisión actual de invalidación de catálogo ([PlaylistCatalogInvalidator.currentRevision]),
     * para detectar si el cálculo en curso ha quedado obsoleto antes de escribirlo. */
    private val currentInvalidationRevision: () -> Long
) {

    /**
     * Lectura síncrona para mostrar un carrusel al instante sin esperar a la primera emisión del
     * `Flow`: el de hoy si sigue vigente, o si no el último calculado (de otra lista o de otro
     * día) como marcador de posición — así la pantalla nunca parte de "nada que mostrar" salvo
     * la primerísima vez.
     */
    fun peekCachedItems(): List<HomeCarouselItem>? {
        PerfTrace.mark("HERO_PEEK_CACHED_ITEMS_START") // INSTRUMENTACIÓN TEMPORAL
        val result = (dailyCache.readToday() ?: dailyCache.peekLastKnown())
            ?.filter { it.hasValidContent() }
            ?.takeIf { it.isNotEmpty() }
        PerfTrace.mark("HERO_PEEK_CACHED_ITEMS_END", "count=${result?.size ?: 0}") // INSTRUMENTACIÓN TEMPORAL
        return result
    }

    /** Borra la caché de disco por completo, sin dejar el "último conocido" como marcador de
     * posición — a diferencia de [com.trama.trama.data.repository.PlaylistCatalogInvalidator.invalidateAll],
     * pensada para cuando ese último conocido ya no es de fiar (p. ej. tras restaurar un backup,
     * donde puede referenciar contenido de una playlist que ya no existe con ese id). */
    fun clearCache() {
        dailyCache.clear()
    }

    /** Vigente para hoy: si esto no es null, no hace falta recalcular nada. */
    private fun freshTodayItems(): List<HomeCarouselItem>? {
        return dailyCache.readToday()
            ?.filter { it.hasValidContent() }
            ?.takeIf { it.isNotEmpty() }
    }

    private fun peekLastKnownItems(): List<HomeCarouselItem>? {
        return dailyCache.peekLastKnown()
            ?.filter { it.hasValidContent() }
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * Emite primero ítems rápidos (catálogo local o caché) y, si hace falta,
     * una segunda tanda enriquecida con backdrops vía API en paralelo.
     *
     * Si no hay caché vigente para hoy (invalidada por un alta/baja de lista, o cambio de día)
     * pero sí hay un carrusel anterior guardado, se emite primero ese como marcador de posición
     * — así la pantalla nunca queda vacía mientras se recalcula — y luego, cuando el nuevo esté
     * listo, se emite y sustituye al anterior. Los tres puntos de carga solo tienen sentido
     * cuando de verdad no hay nada que mostrar todavía (la primerísima vez).
     */
    fun carouselItems(): Flow<List<HomeCarouselItem>> = flow {
        freshTodayItems()?.let { cached ->
            emit(cached)
            coroutineScope {
                launch { runCatching { refreshCatalogSessions() } }
            }
            return@flow
        }

        peekLastKnownItems()?.let { stale -> emit(stale) }

        // Se captura antes de calcular: si mientras tanto llega otra invalidación (el usuario
        // cambia de combinación de listas otra vez), este cálculo habrá quedado obsoleto para
        // cuando termine. La cancelación del job anterior es cooperativa y solo se comprueba en
        // puntos de suspensión — entre que termina enrichSelectedParallel() y se escribe en disco
        // no hay ninguno, así que un cálculo ya obsoleto podía "ganar la carrera" y sobrescribir
        // con datos viejos el resultado correcto de un cálculo más nuevo.
        val startRevision = currentInvalidationRevision()

        val pool = loadVodPool()
        // Sin esto, un pool vacío (p. ej. la última playlist con VOD se acaba de desactivar)
        // dejaba intacta la caché de disco: peekLastKnown()/peekCachedItems() seguían sirviendo
        // el "último conocido" -- películas de una playlist ya desactivada -- para siempre, ya
        // que invalidate() (disparado al activar/desactivar) solo marca valid=false sin borrar.
        // Hay que purgar y emitir vacío explícitamente cuando de verdad no hay nada que mostrar.
        if (pool.movies.isEmpty()) {
            dailyCache.clear()
            emit(emptyList())
            return@flow
        }

        val selected = selectDailyItems(pool.movies, pool.series)
        if (selected.isEmpty()) {
            dailyCache.clear()
            emit(emptyList())
            return@flow
        }

        val carouselItems = enrichSelectedParallel(selected)
            .filterNotNull()
            .filter { it.hasValidContent() }
            .ifEmpty {
                selected.mapNotNull { buildCarouselItemFromCatalog(it) }.filter { it.hasValidContent() }
            }
            // Regla del hero: descartar contenido sin descripción si hay alguno con descripción
            // (excepción: si ninguno la tiene, se deja la lista intacta). Ver HeroDescriptionRule.
            .let(HeroDescriptionRule::preferItemsWithDescription)
        if (carouselItems.isEmpty()) {
            dailyCache.clear()
            emit(emptyList())
            return@flow
        }

        if (currentInvalidationRevision() != startRevision) return@flow

        dailyCache.writeToday(carouselItems)
        emit(carouselItems)
    }.catch { error ->
        TramaLog.w(TAG, "Error al cargar el carrusel del inicio", error)
        emit(emptyList())
    }.flowOn(Dispatchers.IO)

    private suspend fun refreshCatalogSessions() {
        runCatching {
            catalogRepository.loadNovedadesItems(CatalogKind.MOVIES, REFRESH_NOVEDADES_LIMIT)
            catalogRepository.loadNovedadesItems(CatalogKind.SERIES, REFRESH_NOVEDADES_LIMIT)
        }
    }

    private suspend fun loadVodPool(): VodPool {
        CatalogLoadSupervisor.ensureActive(CatalogLoadSupervisor.captureToken())
        val sessionMovies = CatalogSession.get(CatalogKind.MOVIES)?.allItems
            ?.take(NOVEDADES_POOL_LIMIT)
        if (!sessionMovies.isNullOrEmpty()) {
            return VodPool(
                movies = sessionMovies,
                series = CatalogSession.get(CatalogKind.SERIES)?.allItems
                    ?.take(NOVELTIES_SERIES_LIMIT)
                    .orEmpty()
            )
        }

        val movies = catalogRepository.loadNovedadesItems(CatalogKind.MOVIES, NOVEDADES_POOL_LIMIT)
        val series = catalogRepository.loadNovedadesItems(CatalogKind.SERIES, NOVELTIES_SERIES_LIMIT)
        return VodPool(movies = movies, series = series)
    }

    private fun selectDailyItems(
        movies: List<CatalogItem>,
        series: List<CatalogItem>
    ): List<CatalogItem> {
        val moviesWithImages = movies.filter { it.hasDisplayableImage() }
        if (moviesWithImages.isEmpty()) return emptyList()

        val random = Random(LocalDate.now().toEpochDay())
        val used = mutableSetOf<String>()

        val sortedMovies = moviesWithImages.sortedByDescending { it.sortKey }
        val latestMovie = sortedMovies.first()

        val moviePicks = sortedMovies.take(MOVIE_LATEST_COUNT).toMutableList()
        moviePicks.forEach { used += itemKey(it) }
        repeat(MOVIE_RANDOM_COUNT) {
            pickRandom(sortedMovies, used, random)?.let { moviePicks += it }
        }

        val sortedSeries = series.filter { it.hasDisplayableImage() }.sortedByDescending { it.sortKey }
        val seriesPicks = sortedSeries.take(SERIES_LATEST_COUNT).toMutableList()
        seriesPicks.forEach { used += itemKey(it) }
        pickRandom(sortedSeries, used, random)?.let { seriesPicks += it }

        val combined = (moviePicks + seriesPicks)
            .distinctBy { itemKey(it) }
            .filter { it.hasDisplayableImage() }
            .toMutableList()

        combined.shuffle(random)
        combined.removeAll { itemKey(it) == itemKey(latestMovie) }
        combined.add(0, latestMovie)

        return combined
    }

    private fun CatalogItem.hasDisplayableImage(): Boolean {
        return !cover.isNullOrBlank() || !backdrop.isNullOrBlank()
    }

    private fun pickRandom(
        items: List<CatalogItem>,
        used: MutableSet<String>,
        random: Random
    ): CatalogItem? {
        val candidates = items.filter { itemKey(it) !in used }
        if (candidates.isEmpty()) return null
        // Regla del hero: si hay candidatos con sinopsis, sortear SOLO entre ellos (se conserva la
        // aleatoriedad; solo se acota el conjunto). Si ninguno tiene sinopsis, se sortea entre
        // todos como antes. Así `selected` incluye contenido con descripción siempre que el pool
        // tenga alguno, aunque no sea una novedad. Ver HeroDescriptionRule.
        val pool = HeroDescriptionRule.narrowToDescribed(candidates) { it.plot.isNotBlank() }
        val pick = pool[random.nextInt(pool.size)]
        used += itemKey(pick)
        return pick
    }

    private suspend fun enrichSelectedParallel(selected: List<CatalogItem>): List<HomeCarouselItem?> =
        coroutineScope {
            selected.map { item ->
                async {
                    runCatching { buildCarouselItemEnriched(item) }
                        .onFailure { error ->
                            TramaLog.w(TAG, "No se pudo enriquecer ítem del carrusel: ${item.name}", error)
                        }
                        .getOrElse { buildCarouselItemFromCatalog(item) }
                }
            }.awaitAll()
        }

    private fun buildCarouselItemFromCatalog(item: CatalogItem): HomeCarouselItem? {
        val cover = item.cover?.takeIf { it.isNotBlank() }
        val backdrop = item.backdrop?.takeIf { it.isNotBlank() }
        // Móvil: prioridad histórica del carrusel (cover/movie art). Landscape aparte para TV.
        val imageUrl = cover ?: backdrop ?: return null
        val landscapeImageUrl = backdrop?.takeIf { it != cover }

        return HomeCarouselItem(
            title = item.name,
            description = PlotSummaryFormatter.summarize(item.plot),
            imageUrl = imageUrl,
            thumbnailUrl = cover?.takeIf { it != imageUrl },
            landscapeImageUrl = landscapeImageUrl,
            itemId = item.id,
            kind = item.kind,
            playlistId = item.playlistId
        )
    }

    private suspend fun buildCarouselItemEnriched(item: CatalogItem): HomeCarouselItem? {
        if (!item.hasDisplayableImage()) return null
        val enriched = detailRepository.enrich(item)
        val cover = item.cover?.takeIf { it.isNotBlank() }
        // Landscape solo para Hero TV; el carrusel móvil sigue con cover.
        val landscapeImageUrl = TextFormatter.pickFirstNonBlank(
            enriched.backdropUrl?.takeIf { it != cover },
            item.backdrop?.takeIf { it != cover }
        )
        val imageUrl = cover ?: landscapeImageUrl ?: return null
        val plot = enriched.plot?.takeIf { it.isNotBlank() } ?: item.plot

        return HomeCarouselItem(
            title = enriched.title.ifBlank { item.name },
            description = PlotSummaryFormatter.summarize(plot),
            imageUrl = imageUrl,
            thumbnailUrl = cover?.takeIf { it != imageUrl },
            landscapeImageUrl = landscapeImageUrl,
            itemId = item.id,
            kind = item.kind,
            playlistId = item.playlistId
        )
    }

    private fun itemKey(item: CatalogItem) = "${item.kind.name}:${item.id}"

    private data class VodPool(
        val movies: List<CatalogItem>,
        val series: List<CatalogItem>
    )

    companion object {
        private const val TAG = "HomeCarouselRepository"
        private const val MOVIE_LATEST_COUNT = 3
        private const val MOVIE_RANDOM_COUNT = 2
        private const val SERIES_LATEST_COUNT = 2
        private const val NOVEDADES_POOL_LIMIT = 80
        private const val NOVELTIES_SERIES_LIMIT = 50
        private const val REFRESH_NOVEDADES_LIMIT = 15
    }
}
