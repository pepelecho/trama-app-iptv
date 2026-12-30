package com.trama.trama.data.repository

import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.ui.components.SyncNoticeCenter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

class PlaylistUpdateCoordinator(
    private val playlistRepository: PlaylistRepository,
    private val refreshJobStore: PlaylistRefreshJobStore,
    /** Avisos visibles ("Actualizando lista…"). SOLO para trabajo provocado por el usuario. */
    private val syncNotices: SyncNoticeCenter? = null
) {

    enum class Trigger {
        PERIODIC,
        APP_LAUNCH
    }

    private val _initialSyncInProgress = MutableStateFlow(false)

    /** Contador de referencias: el worker periódico y el chequeo de arranque comparten esta misma
     * instancia y pueden solaparse (p. ej. el worker por hora dispara justo cuando se abre la
     * app). Sin contar cuántas llamadas en curso hay, la que termine antes apagaría la señal
     * mientras la otra sigue sincronizando — dejando a Inicio salir del estado de carga con el
     * catálogo todavía a medias. */
    private val activeInitialSyncs = AtomicInteger(0)

    /** True mientras se está resincronizando desde cero al menos una playlist habilitada cuya
     * caché de catálogo estaba vacía/inaccesible al empezar (instalación nueva, o justo después
     * de restaurar un backup — ver [PlaylistRepository.isPlaylistCacheInaccessible] y el purgado
     * de caché en `GeneralSettingsFragment.performRestore`). A diferencia de un refresco periódico
     * normal (que no toca esta señal), aquí la UI de Inicio no tiene ningún contenido fiable que
     * mostrar mientras tanto — ni el nuevo (aún no llegó) ni el anterior (ya no corresponde a lo
     * que hay en `playlists`) — así que debe mostrar un estado de carga explícito en vez de listas
     * vacías o restos de caché desactualizada. */
    val initialSyncInProgress: StateFlow<Boolean> = _initialSyncInProgress.asStateFlow()

    /**
     * ¿Hay alguna lista habilitada SIN catálogo utilizable (recién restaurada de un backup,
     * instalación nueva, primera importación interrumpida)? Las Activities raíz lo consultan para
     * NO aplicar su espera de arranque antes de [runDueUpdates]: esa espera protege el primer
     * zapeo, y sin catálogo no hay nada que zapear; solo retrasaba el comienzo de la
     * sincronización (y con él su aviso en pantalla) con la app vacía.
     */
    suspend fun hasPendingInitialSync(): Boolean =
        playlistRepository.getEnabledPlaylists().any { needsInitialSync(it) }

    // `lastUpdate == null`: primera importación que no llegó a terminar (el proceso murió a
    // mitad). Como se publica por fases, puede tener ya filas y no parecer "sin catálogo":
    // se repite igualmente (ver PlaylistRefreshService).
    private suspend fun needsInitialSync(playlist: PlaylistEntity): Boolean =
        playlist.lastUpdate == null || playlistRepository.isPlaylistCacheInaccessible(playlist)

    suspend fun runDueUpdates(trigger: Trigger): Boolean = coroutineScope {
        val playlists = playlistRepository.getEnabledPlaylists()
        val missingCatalogIds = playlists
            .filter { needsInitialSync(it) }
            .map { it.id }
            .toSet()
        val due = playlists.filter { playlist ->
            playlist.id in missingCatalogIds || when (trigger) {
                Trigger.PERIODIC -> PlaylistUpdatePolicy.shouldRefreshByInterval(playlist)
                Trigger.APP_LAUNCH -> PlaylistUpdatePolicy.shouldRefreshOnAppLaunch(playlist)
            }
        }
        CatalogDebugLog.catalog(
            "runDueUpdates trigger=$trigger enabled=${playlists.map { it.id }} due=${due.map { it.id }} " +
                "missingCatalog=$missingCatalogIds"
        )
        // Coherencia tras un restore: catálogo embebido en selectedCategories vs filas reales.
        for (playlist in playlists) {
            CatalogDebugLog.catalog(
                "STATE ${playlistRepository.describeCatalogStateForDiagnostics(playlist.id)} " +
                    "initialSyncInProgress=${_initialSyncInProgress.value}"
            )
        }
        if (due.isEmpty()) return@coroutineScope false

        val hasMissingCatalog = due.any { it.id in missingCatalogIds }
        if (hasMissingCatalog && activeInitialSyncs.incrementAndGet() == 1) {
            _initialSyncInProgress.value = true
            CatalogDebugLog.catalog("IMPORT START initialSyncInProgress=true (missing catalog)")
        }
        // Aviso visible SOLO si lo ha provocado el usuario: abrir la app (APP_LAUNCH, siempre en
        // primer plano) con una lista que no tiene NADA de catálogo — backup recién restaurado o
        // primera importación sin terminar. NUNCA en el refresco periódico (worker en segundo
        // plano), ni en "actualizar al abrir"/por intervalo de una lista ya instalada, ni por una
        // lista a la que solo le falte un tipo de contenido: esos son mantenimiento automático y
        // el usuario no debe enterarse.
        val userVisible = trigger == Trigger.APP_LAUNCH && due.any {
            it.lastUpdate == null || playlistRepository.isPlaylistCacheInaccessible(it.id)
        }
        if (userVisible) syncNotices?.started(SyncNoticeCenter.Kind.LIST)
        var allSucceeded = false
        try {
            val results = due.map { playlist ->
                async {
                    val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
                    refreshJobStore.startRefreshAndAwait(playlist, stored)
                }
            }.awaitAll()

            allSucceeded = results.all { it }
            !allSucceeded
        } finally {
            if (userVisible) syncNotices?.finished(SyncNoticeCenter.Kind.LIST, success = allSucceeded)
            if (hasMissingCatalog && activeInitialSyncs.decrementAndGet() == 0) {
                _initialSyncInProgress.value = false
                CatalogDebugLog.catalog("CATALOG READY initialSyncInProgress=false allSucceeded=$allSucceeded")
            } else {
                CatalogDebugLog.catalog("runDueUpdates finished allSucceeded=$allSucceeded hasMissingCatalog=$hasMissingCatalog")
            }
        }
    }

    /**
     * Importación de UNA playlist disparada manualmente (alta nueva o reanálisis desde el editor,
     * ver [PlaylistImportWorker]/[com.trama.trama.ui.fragments.settings.PlaylistEditorViewModel.
     * startRefresh]). Antes esto llamaba directamente a [PlaylistRefreshJobStore.
     * startRefreshAndAwait] sin pasar por este coordinador, así que nunca activaba
     * [initialSyncInProgress] - la app dejó de mostrar el loader centrado de Inicio (y no había
     * ningún indicador en Cine/Series) mientras la importación estaba en curso. Participa en el
     * mismo contador de referencias que [runDueUpdates] para que ambas fuentes compartan la misma
     * señal sin pisarse si se solapan.
     */
    suspend fun runSingleImport(
        playlist: PlaylistEntity,
        stored: StoredCategorySelection,
        /** `false` = reintento automático de WorkManager tras un fallo: es segundo plano, sin aviso. */
        userVisible: Boolean = true
    ): Boolean {
        if (activeInitialSyncs.incrementAndGet() == 1) {
            _initialSyncInProgress.value = true
        }
        // Lo pide el usuario («Actualizar lista» o cargar una lista): aviso visible.
        if (userVisible) syncNotices?.started(SyncNoticeCenter.Kind.LIST)
        var succeeded = false
        return try {
            succeeded = refreshJobStore.startRefreshAndAwait(playlist, stored)
            succeeded
        } finally {
            if (userVisible) syncNotices?.finished(SyncNoticeCenter.Kind.LIST, success = succeeded)
            if (activeInitialSyncs.decrementAndGet() == 0) {
                _initialSyncInProgress.value = false
            }
        }
    }
}
