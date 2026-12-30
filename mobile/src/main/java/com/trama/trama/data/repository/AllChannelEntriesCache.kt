package com.trama.trama.data.repository

import com.trama.trama.data.model.tv.TvGuideChannelEntry
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Caché compartida del recorrido completo del catálogo
 * ([TvGuideRepository.loadAllChannelEntries] sin filtro de playlist) por revisión
 * ([PlaylistCatalogInvalidator]). Antes cada consumidor (zapeo del reproductor
 * -PlayerZapChannelLoader-, fila "En directo" del Home -HomeLiveRepository-, resolución de EPG
 * fuera de guía -PlayerChannelEpgEnricher-) mantenía su propio caché privado con la misma clave
 * de revisión: el primero en pedirlo tras un cambio de catálogo pagaba el escaneo completo
 * (varios segundos con catálogos grandes) y, poco después, el siguiente consumidor volvía a
 * pagar exactamente el mismo escaneo por separado, aunque el resultado fuera idéntico. Al
 * compartirlo aquí, el segundo (típicamente el reproductor, abierto después de que el usuario ya
 * haya visitado el Home) reutiliza el trabajo del primero en vez de repetirlo.
 */
class AllChannelEntriesCache(
    private val tvGuideRepository: TvGuideRepository,
    private val currentCatalogRevision: () -> Long
) {
    private val mutex = Mutex()

    @Volatile
    private var cachedRevision: Long? = null

    @Volatile
    private var cachedEntries: List<TvGuideChannelEntry> = emptyList()

    suspend fun get(forceRefresh: Boolean = false): List<TvGuideChannelEntry> = mutex.withLock {
        val revision = currentCatalogRevision()
        if (!forceRefresh && revision == cachedRevision && cachedEntries.isNotEmpty()) {
            return@withLock cachedEntries
        }
        val fresh = tvGuideRepository.loadAllChannelEntries()
        cachedRevision = revision
        cachedEntries = fresh
        fresh
    }

    /** Lo que ya esté cargado para la revisión vigente, SIN provocar el recorrido si no lo está
     *  (`null`). Para quien solo necesita parte del catálogo y puede cargársela más barata. */
    fun peek(): List<TvGuideChannelEntry>? =
        cachedEntries.takeIf { it.isNotEmpty() && cachedRevision == currentCatalogRevision() }

    fun invalidate() {
        cachedRevision = null
        cachedEntries = emptyList()
    }
}
