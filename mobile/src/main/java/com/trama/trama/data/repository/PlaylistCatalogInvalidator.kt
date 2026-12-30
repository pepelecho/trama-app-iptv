package com.trama.trama.data.repository

import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.cache.HomeCarouselDailyCache
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.ui.catalog.CatalogLoadSupervisor
import com.trama.trama.ui.catalog.CatalogSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Invalida cachés de catálogo cuando cambia qué listas están activas. */
class PlaylistCatalogInvalidator(
    private val homeCarouselDailyCache: HomeCarouselDailyCache,
    private val catalogRepository: CatalogRepository,
    private val catalogDetailRepository: CatalogDetailRepository,
    private val tvGuideRepository: TvGuideRepository,
    private val homeCatalogRepository: HomeCatalogRepository,
    private val homeLiveRepository: HomeLiveRepository,
    private val homeTmdbRepository: HomeTmdbRepository,
    private val userSavedContentReconciler: UserSavedContentReconciler,
    private val sportsChannelsRepository: SportsChannelsRepository,
    private val applicationScope: CoroutineScope? = null
) {

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun invalidateAll() {
        CatalogLoadSupervisor.cancelAll()
        _revision.update { it + 1 }
        CatalogDebugLog.catalog("INVALIDATE all -> revision=${_revision.value}")
        CatalogSession.invalidateAll()
        catalogRepository.invalidateStructureCache()
        // No se borra: el carrusel anterior sigue disponible como marcador de posición mientras
        // se recalcula uno nuevo, para no dejar el carrusel del inicio vacío al añadir/eliminar
        // una lista (ver HomeCarouselDailyCache/HomeCarouselRepository).
        homeCarouselDailyCache.invalidate()
        catalogDetailRepository.clearMemoryCache()
        applicationScope?.launch {
            catalogDetailRepository.clearPersistedCache()
        }
        tvGuideRepository.invalidateCache()
        homeCatalogRepository.invalidateCache()
        homeLiveRepository.invalidateCache()
        homeTmdbRepository.invalidateCache()
        sportsChannelsRepository.invalidateCaches()
        sportsChannelsRepository.scheduleReconcileSelection()
        userSavedContentReconciler.scheduleReconcile()
        prewarmMovieAndSeriesStructure()
    }

    /**
     * Una PRIMERA importación acaba de dejar visible una parte de su catálogo (TV, películas...)
     * y sigue descargando el resto (ver PlaylistRefreshService). Las pantallas recargan, igual que
     * con [invalidateForPlaylistRefresh], pero a propósito NO se reconcilia nada contra ese
     * catálogo a medias: el reconciliador de Mi lista/historial daría por huérfano (y BORRARÍA)
     * todo lo guardado de los tipos que aún no han llegado, y la selección de canales de Deportes
     * igual. Eso se hace una sola vez, al terminar, con el catálogo completo.
     */
    fun invalidateForPartialImport() {
        CatalogLoadSupervisor.cancelAll()
        _revision.update { it + 1 }
        CatalogDebugLog.catalog("INVALIDATE partialImport -> revision=${_revision.value} (sessions+structure+home caches, no reconcile)")
        CatalogSession.invalidateAll()
        catalogRepository.invalidateStructureCache()
        homeCarouselDailyCache.invalidate()
        tvGuideRepository.invalidateCache()
        homeCatalogRepository.invalidateCache()
        homeLiveRepository.invalidateCache()
        homeTmdbRepository.invalidateCache()
        sportsChannelsRepository.invalidateCaches()
        prewarmMovieAndSeriesStructure()
    }

    fun invalidateForPlaylistRefresh(playlistId: Long) {
        CatalogLoadSupervisor.cancelAll()
        _revision.update { it + 1 }
        CatalogDebugLog.catalog("INVALIDATE playlistRefresh playlistId=$playlistId -> revision=${_revision.value} (+detail cache, +reconcile)")
        CatalogSession.invalidateAll()
        catalogRepository.invalidateStructureCache()
        // No se borra: el carrusel anterior sigue disponible como marcador de posición mientras
        // se recalcula uno nuevo, para no dejar el carrusel del inicio vacío al añadir/eliminar
        // una lista (ver HomeCarouselDailyCache/HomeCarouselRepository).
        homeCarouselDailyCache.invalidate()
        catalogDetailRepository.clearMemoryCache()
        applicationScope?.launch {
            catalogDetailRepository.clearPersistedCache(playlistId)
        }
        tvGuideRepository.invalidateCache()
        homeCatalogRepository.invalidateCache()
        homeLiveRepository.invalidateCache()
        homeTmdbRepository.invalidateCache()
        sportsChannelsRepository.invalidateCaches()
        sportsChannelsRepository.scheduleReconcileSelection()
        userSavedContentReconciler.scheduleReconcile()
        prewarmMovieAndSeriesStructure()
    }

    fun currentRevision(): Long = revision.value

    /**
     * Reconstruye en segundo plano la estructura (categorías) de Cine y Series
     * justo después de invalidar, usando la variante barata sin ítems
     * (la misma que ya precalienta Inicio con éxito). Sin esto, el primer
     * `CatalogRepository.getOrBuildStructure()` tras un cambio de listas lo
     * dispara Cine/Series directamente con la variante cara (estructura +
     * ítems), y si el usuario entra ahí antes que a Inicio ve la pantalla
     * anterior sin cambios (o, en catálogos enormes como Cine con decenas de
     * miles de categorías, puede quedarse en blanco - ver CatalogBrowseHelper).
     * Al pre-calentar aquí, cuando el usuario visite Cine/Series la
     * estructura ya está en `structureCache` y solo falta cargar los ítems
     * de las primeras categorías, igual de rápido que cuando se pasa por
     * Inicio primero.
     */
    private fun prewarmMovieAndSeriesStructure() {
        val scope = applicationScope ?: return
        scope.launch {
            runCatching { catalogRepository.buildMetadataSnapshot(CatalogKind.MOVIES) }
                .onFailure { TramaLog.w(TAG, "No se pudo precalentar estructura de Cine tras invalidación", it) }
        }
        scope.launch {
            runCatching { catalogRepository.buildMetadataSnapshot(CatalogKind.SERIES) }
                .onFailure { TramaLog.w(TAG, "No se pudo precalentar estructura de Series tras invalidación", it) }
        }
    }

    companion object {
        private const val TAG = "PlaylistCatalogInvalidator"
    }
}
