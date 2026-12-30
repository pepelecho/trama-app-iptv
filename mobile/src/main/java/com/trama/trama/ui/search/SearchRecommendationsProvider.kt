package com.trama.trama.ui.search

import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.repository.CatalogRepository
import com.trama.trama.data.repository.HomeTmdbRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Recomendaciones para el estado inicial del buscador (antes de escribir nada). Combina, sin
 * introducir ninguna fuente de datos nueva:
 * - lo popular en TMDB ya vinculado al catálogo local ([HomeTmdbRepository.loadTopContent], con
 *   su propia caché diaria — sin coste de red si ya está caliente, que es lo habitual porque
 *   Inicio ya la calienta);
 * - lo recién añadido a las playlists del usuario ([CatalogRepository.loadNovedadesItems],
 *   consulta indexada y acotada, el mismo método que ya usa Inicio/"ver más").
 *
 * El pool de candidatos se construye una sola vez por instancia (una por visita a la pantalla de
 * búsqueda) y se reutiliza para cada nueva selección: "cambiar de recomendaciones" es solo
 * reordenar unos pocos objetos ya en memoria, nunca una nueva consulta a red o a Room.
 */
class SearchRecommendationsProvider(
    private val catalogRepository: CatalogRepository,
    private val homeTmdbRepository: HomeTmdbRepository
) {

    @Volatile
    private var pool: List<CatalogItem>? = null

    suspend fun recommendations(limit: Int): List<CatalogItem> = withContext(Dispatchers.IO) {
        val candidates = pool ?: buildPool().also { pool = it }
        if (candidates.isEmpty()) return@withContext emptyList()
        sample(candidates, limit)
    }

    private suspend fun buildPool(): List<CatalogItem> {
        val popular = runCatching {
            (homeTmdbRepository.peekCached() ?: homeTmdbRepository.loadTopContent())
                .takeIf { it.enabled }
                ?.let { it.topMovies + it.topSeries }
                ?.mapNotNull { it.sourceItem }
                .orEmpty()
        }.getOrDefault(emptyList())

        val freshMovies = runCatching {
            catalogRepository.loadNovedadesItems(CatalogKind.MOVIES, NOVEDADES_POOL_LIMIT)
        }.getOrDefault(emptyList())
        val freshSeries = runCatching {
            catalogRepository.loadNovedadesItems(CatalogKind.SERIES, NOVEDADES_POOL_LIMIT)
        }.getOrDefault(emptyList())

        return (popular + freshMovies + freshSeries).distinctBy(::itemKey)
    }

    /**
     * Baraja primero y ordena por valoración después (orden estable): así, cuando el proveedor no
     * incluye `rating` para la mayoría del contenido (habitual en catálogos IPTV) y muchos ítems
     * empatan, ese empate se resuelve con el orden ya aleatorio en vez de con el orden de llegada
     * al pool — si no, la "porción de calidad" sería siempre la misma franja inicial del pool.
     * Con valoraciones reales, sí prevalece lo mejor valorado sobre el resto.
     */
    private fun sample(candidates: List<CatalogItem>, limit: Int): List<CatalogItem> {
        if (candidates.size <= limit) return candidates.shuffled()
        val sorted = candidates.shuffled().sortedByDescending { ratingOf(it) }
        val qualitySliceSize = (sorted.size * QUALITY_SLICE_RATIO).toInt().coerceAtLeast(limit)
        return sorted.take(qualitySliceSize).shuffled().take(limit)
    }

    private fun ratingOf(item: CatalogItem): Double = item.rating?.trim()?.toDoubleOrNull() ?: 0.0

    private fun itemKey(item: CatalogItem): String = "${item.kind.name}:${item.playlistId ?: 0L}:${item.id}"

    companion object {
        private const val NOVEDADES_POOL_LIMIT = 40
        private const val QUALITY_SLICE_RATIO = 0.6
    }
}
