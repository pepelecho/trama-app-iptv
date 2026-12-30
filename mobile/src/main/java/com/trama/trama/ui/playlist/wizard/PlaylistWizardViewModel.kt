package com.trama.trama.ui.playlist.wizard

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.data.catalog.CatalogIngestionIds
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.CategoryGroups
import com.trama.trama.data.model.playlists.SelectedCategories
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.model.playlists.mergeWithExisting
import com.trama.trama.data.remote.xtream.XtreamEpgHelper
import com.trama.trama.data.repository.EpgSourceRepository
import com.trama.trama.data.repository.PlaylistCatalogInvalidator
import com.trama.trama.data.repository.PlaylistRefreshJobStore
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.core.util.PlaylistUrlHelper
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * La importación (análisis + escritura incremental en Room) ya no corre aquí: se dispara como
 * trabajo de [com.trama.trama.data.worker.PlaylistImportWorker] vía WorkManager — sobrevive al
 * cierre del asistente y a la recreación del proceso — y este ViewModel solo observa su progreso
 * a través de [PlaylistRefreshJobStore], la misma infraestructura que ya usaba el refresco
 * periódico/manual (toda la importación en segundo plano).
 */
class PlaylistWizardViewModel(
    private val playlistRepository: PlaylistRepository,
    private val epgSourceRepository: EpgSourceRepository,
    private val catalogInvalidator: PlaylistCatalogInvalidator,
    private val refreshJobStore: PlaylistRefreshJobStore,
    private val enqueueImport: (Long) -> Unit,
    private val cancelImport: (Long) -> Unit,
    /** Actualización EPG de UNA playlist (playlistId, userAgent), lanzada al dar de alta una lista
     *  nueva con TV: fuera del primer arranque nada más la dispara hasta el worker periódico. */
    private val startEpgRefresh: (Long, String?) -> Unit = { _, _ -> }
) : ViewModel() {

    /** Id de la playlist (real, ya sea nueva o existente) contra la que corre la importación en
     * curso — sirve para observar su progreso, cancelarla y para el guardado final. */
    private var targetPlaylistId: Long? = null

    private var jobObservation: Job? = null

    private val _currentStep = MutableLiveData(WizardStep.PLAYLIST_DATA)
    val currentStep: LiveData<WizardStep> = _currentStep

    private val _analysisState = MutableLiveData<AnalysisUiState>(AnalysisUiState.Idle)
    val analysisState: LiveData<AnalysisUiState> = _analysisState

    private val _saveState = MutableLiveData<SaveUiState>(SaveUiState.Idle)
    val saveState: LiveData<SaveUiState> = _saveState

    private val _loadState = MutableLiveData<LoadUiState>(LoadUiState.Idle)
    val loadState: LiveData<LoadUiState> = _loadState

    var playlistId: Long? = null
        private set

    var existingPlaylist: PlaylistEntity? = null
        private set

    /** Id a excluir al comprobar nombres duplicados: el real de una edición en curso, o el de la
     * playlist "borrador" que [startAnalysis] ya inserta en Room en el paso de conexión durante
     * el alta -- sin esto, ese borrador (que ya lleva en Room el nombre elegido) se detecta a sí
     * mismo como duplicado en los pasos posteriores (categorías/guardado final) y bloquea el
     * asistente sin ningún error visible, porque el banner vive en el paso "Datos de la lista",
     * ya no visible en ese punto. */
    val nameCheckExcludeId: Long
        get() = targetPlaylistId ?: existingPlaylist?.id ?: 0L

    val categoryGroups: CategoryGroups?
        get() = (_analysisState.value as? AnalysisUiState.Success)?.categoryGroups

    /** Primer paso (solo móvil): el usuario ya eligió «Añadir nuevos datos» (sobrevive a recrear la vista). */
    var startChoiceDone: Boolean = false

    val isEditMode: Boolean
        get() = playlistId != null

    fun loadPlaylist(id: Long) {
        playlistId = id
        _loadState.value = LoadUiState.Loading

        viewModelScope.launch {
            try {
                val playlist = playlistRepository.getPlaylistById(id)
                if (playlist == null) {
                    _loadState.value = LoadUiState.Error("No se encontró la lista")
                    return@launch
                }
                existingPlaylist = playlist
                val m3uEpgUrl = if (playlist.type == PlaylistType.M3U) {
                    epgSourceRepository.getSources(id).firstOrNull()?.url
                } else {
                    null
                }
                _loadState.value = LoadUiState.Success(playlist, m3uEpgUrl)
                reconnectToRunningImportIfAny(id)
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al cargar playlist", e)
                _loadState.value = LoadUiState.Error(
                    "No se pudo cargar la lista"
                )
            }
        }
    }

    /**
     * Reanudación: si al abrir el asistente
     * ya hay una importación corriendo para esta playlist — se cerró el asistente y se ha vuelto a
     * abrir, o el proceso se recreó y WorkManager la ha retomado — nos enganchamos a su progreso en
     * vez de obligar al usuario a repetirla.
     */
    private fun reconnectToRunningImportIfAny(id: Long) {
        val jobState = refreshJobStore.observe(id).value
        if (jobState.phase != PlaylistRefreshJobStore.Phase.RUNNING) return
        targetPlaylistId = id
        _analysisState.value = AnalysisUiState.Running(jobState.progress, jobState.message)
        _currentStep.value = WizardStep.ANALYSIS
        observeImportJob(id)
    }

    fun goToStep(step: WizardStep) {
        _currentStep.value = step
    }

    fun goToPreviousStep(allowRegionStep: Boolean): Boolean {
        return when (_currentStep.value) {
            WizardStep.PLAYLIST_DATA, null -> false
            WizardStep.CONNECTION -> {
                goToStep(WizardStep.PLAYLIST_DATA)
                true
            }
            WizardStep.ANALYSIS -> {
                cancelAnalysis()
                goToStep(WizardStep.CONNECTION)
                true
            }
            WizardStep.CATEGORIES -> {
                cancelAnalysis()
                goToStep(WizardStep.CONNECTION)
                true
            }
            WizardStep.REGION -> {
                if (!allowRegionStep) return false
                goToStep(WizardStep.CATEGORIES)
                true
            }
        }
    }

    /**
     * [draftPlaylist] es la entidad completa que ya construye la pantalla a partir del
     * formulario. Aquí se persiste de inmediato (alta → fila nueva; edición → actualiza la
     * existente) y se dispara la importación en segundo plano; el asistente pasa a observar su
     * progreso sin volver a bloquearse por ella.
     */
    fun startAnalysis(draftPlaylist: PlaylistEntity, m3uEpgUrl: String?) {
        if (_analysisState.value is AnalysisUiState.Running) return

        _analysisState.value = AnalysisUiState.Running(0, "Iniciando importación…")
        _currentStep.value = WizardStep.ANALYSIS

        viewModelScope.launch {
            try {
                val targetId = existingPlaylist?.let { existing ->
                    val merged = draftPlaylist.copy(
                        id = existing.id,
                        createdAt = existing.createdAt,
                        position = existing.position,
                        enabled = true,
                        selectedCategories = existing.selectedCategories
                    )
                    playlistRepository.updatePlaylist(merged)
                    existing.id
                } ?: reusePendingDraft(draftPlaylist) ?: run {
                    val position = playlistRepository.getNextPosition()
                    playlistRepository.insertPlaylist(draftPlaylist.copy(enabled = true, position = position))
                }
                targetPlaylistId = targetId
                saveEpgSources(targetId, draftPlaylist, m3uEpgUrl)
                enqueueImport(targetId)
                observeImportJob(targetId)
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al iniciar la importación", e)
                _analysisState.value = AnalysisUiState.Error("No se pudo iniciar la importación")
                _currentStep.value = WizardStep.CONNECTION
            }
        }
    }

    /**
     * Si este asistente ya insertó un borrador que sigue en Room (un intento anterior que falló a
     * medias, antes de poder descartarlo), el nuevo intento lo REUTILIZA en vez de insertar otra
     * fila con el mismo nombre. `null` = no hay borrador vivo y toca insertar.
     */
    private suspend fun reusePendingDraft(draftPlaylist: PlaylistEntity): Long? {
        val draftId = targetPlaylistId ?: return null
        val current = playlistRepository.getPlaylistById(draftId) ?: return null
        playlistRepository.updatePlaylist(
            draftPlaylist.copy(
                id = draftId,
                createdAt = current.createdAt,
                position = current.position,
                enabled = true
            )
        )
        return draftId
    }

    private fun observeImportJob(targetId: Long) {
        jobObservation?.cancel()
        jobObservation = viewModelScope.launch {
            refreshJobStore.observe(targetId).collect { job ->
                when (job.phase) {
                    PlaylistRefreshJobStore.Phase.RUNNING ->
                        _analysisState.value = AnalysisUiState.Running(job.progress, job.message)
                    PlaylistRefreshJobStore.Phase.SUCCESS -> {
                        onImportSucceeded(targetId)
                        jobObservation?.cancel()
                    }
                    PlaylistRefreshJobStore.Phase.ERROR -> {
                        discardFailedDraft(targetId)
                        _analysisState.value = AnalysisUiState.Error(
                            job.errorMessage ?: "No se pudo analizar la playlist"
                        )
                        _currentStep.value = WizardStep.CONNECTION
                        jobObservation?.cancel()
                    }
                    PlaylistRefreshJobStore.Phase.IDLE -> Unit
                }
            }
        }
    }

    private fun onImportSucceeded(targetId: Long) {
        viewModelScope.launch {
            try {
                val groups = playlistRepository.loadCategoryGroups(targetId)
                    ?: CategoryGroups(live = emptyList(), vod = emptyList(), series = emptyList())
                // Fusiona con el StoredCategorySelection completo, no solo con `.selection`: sin
                // el displayOrder guardado, filterExisting() no puede distinguir "nunca se
                // configuró nada" de "se deseleccionó todo a propósito" y revierte a
                // seleccionarlo todo de nuevo.
                val savedSelection = SelectedCategoriesCodec.decode(existingPlaylist?.selectedCategories)
                val selection = groups.mergeWithExisting(savedSelection).selection
                _analysisState.value = AnalysisUiState.Success(categoryGroups = groups, selection = selection)
                _currentStep.value = WizardStep.CATEGORIES
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al cargar categorías tras importar", e)
                discardFailedDraft(targetId)
                _analysisState.value = AnalysisUiState.Error("No se pudieron cargar las categorías importadas")
                _currentStep.value = WizardStep.CONNECTION
            }
        }
    }

    /**
     * El análisis de una lista NUEVA ha fallado: su fila "borrador" (insertada en [startAnalysis]
     * para poder importar en segundo plano) se descarta. Antes se quedaba en Room: aparecía en
     * Opciones como una lista con 0 categorías y, al reintentar desde el paso de conexión,
     * [startAnalysis] insertaba OTRA fila con el mismo nombre (la comprobación de duplicados se
     * hace en el paso anterior y excluye el borrador en curso) → dos listas iguales.
     * Reanalizar una lista ya existente no pasa por aquí: su fila es real, no un borrador.
     */
    private fun discardFailedDraft(targetId: Long) {
        if (existingPlaylist != null || targetPlaylistId != targetId) return
        targetPlaylistId = null
        viewModelScope.launch {
            runCatching { playlistRepository.discardDraftPlaylist(targetId) }
                .onFailure { e -> TramaLog.w(TAG, "Error al descartar el borrador tras un análisis fallido", e) }
        }
    }

    /**
     * Cancelación explícita (el usuario retrocede desde ANALYSIS/CATEGORIES para cambiar datos de
     * conexión) — distinta de cerrar el asistente sin más, que no debe cancelar nada. Detiene el
     * trabajo de WorkManager y descarta lo que se hubiera escrito: la playlist borrador entera si
     * era una lista nueva, o solo el staging si era una reanalizada (su catálogo anterior no se
     * toca).
     */
    private fun cancelAnalysis() {
        jobObservation?.cancel()
        jobObservation = null
        val targetId = targetPlaylistId ?: return
        targetPlaylistId = null
        val wasEditingExisting = existingPlaylist != null
        cancelImport(targetId)
        viewModelScope.launch {
            runCatching {
                if (wasEditingExisting) {
                    playlistRepository.discardStagedIngestion(CatalogIngestionIds.stagingIdFor(targetId))
                } else {
                    playlistRepository.discardDraftPlaylist(targetId)
                }
            }.onFailure { e -> TramaLog.w(TAG, "Error al cancelar importación pendiente", e) }
        }
        _analysisState.value = AnalysisUiState.Idle
    }

    fun savePlaylist(
        playlist: PlaylistEntity,
        selection: SelectedCategories,
        catalog: CategoryGroups
    ) {
        val targetId = targetPlaylistId ?: existingPlaylist?.id
        if (targetId == null) {
            _saveState.value = SaveUiState.Error("No se pudo guardar la lista")
            return
        }
        if (_saveState.value is SaveUiState.Saving) return
        _saveState.value = SaveUiState.Saving

        viewModelScope.launch {
            try {
                val stored = StoredCategorySelection(
                    selection = selection,
                    displayOrder = SelectedCategories(
                        live = catalog.live.map { it.id },
                        vod = catalog.vod.map { it.id },
                        series = catalog.series.map { it.id }
                    ),
                    catalog = catalog
                )
                val encoded = SelectedCategoriesCodec.encode(stored)
                val current = playlistRepository.getPlaylistById(targetId)
                if (current == null) {
                    _saveState.value = SaveUiState.Error("No se pudo guardar la lista")
                    return@launch
                }
                val toSave = playlist.copy(
                    id = targetId,
                    createdAt = current.createdAt,
                    position = current.position,
                    enabled = true,
                    selectedCategories = encoded,
                    lastUpdate = current.lastUpdate,
                    epgUrl = null
                )
                playlistRepository.updatePlaylist(toSave)
                catalogInvalidator.invalidateAll()
                // Solo altas nuevas con TV y alguna fuente EPG activa con URL (reanalizar una lista
                // existente no cambia). Sin fuentes no se lanza nada: no quedaría un resultado
                // "sin fuentes" pendiente que el editor enseñaría más tarde.
                val shouldRefreshEpg = existingPlaylist == null && toSave.includeTv &&
                    runCatching {
                        epgSourceRepository.getSources(targetId).any { it.enabled && it.url.isNotBlank() }
                    }.getOrDefault(false)
                if (shouldRefreshEpg) {
                    startEpgRefresh(targetId, toSave.userAgent)
                }
                targetPlaylistId = null
                _saveState.value = SaveUiState.Success
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al guardar playlist", e)
                _saveState.value = SaveUiState.Error(
                    "No se pudo guardar la lista. Inténtalo de nuevo."
                )
            }
        }
    }

    private suspend fun saveEpgSources(
        playlistId: Long,
        playlist: PlaylistEntity,
        m3uEpgUrl: String?
    ) {
        when (playlist.type) {
            PlaylistType.M3U -> saveM3uEpgSource(playlistId, m3uEpgUrl)
            PlaylistType.XTREAM -> saveXtreamEpgSource(playlistId, playlist)
        }
    }

    private suspend fun saveM3uEpgSource(playlistId: Long, epgUrl: String?) {
        val normalized = epgUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { PlaylistUrlHelper.normalizeHttpUrl(it) }
            ?: return

        val existing = epgSourceRepository.getSources(playlistId)
        if (existing.isEmpty()) {
            epgSourceRepository.insert(
                EpgSourceEntity(
                    playlistId = playlistId,
                    name = "EPG principal",
                    url = normalized,
                    isDefault = true,
                    position = 0
                )
            )
        } else {
            val target = existing.firstOrNull { it.isDefault } ?: existing.first()
            epgSourceRepository.update(target.copy(url = normalized))
        }
    }

    private suspend fun saveXtreamEpgSource(playlistId: Long, playlist: PlaylistEntity) {
        val serverUrl = playlist.serverUrl?.trim().orEmpty()
        val username = playlist.username?.trim().orEmpty()
        val password = playlist.password.orEmpty()
        if (serverUrl.isEmpty() || username.isEmpty()) return

        val epgUrl = XtreamEpgHelper.buildXmlTvUrl(serverUrl, username, password)
        val sourceName = XtreamEpgHelper.defaultSourceName()
        val existing = epgSourceRepository.getSources(playlistId)

        if (existing.isEmpty()) {
            epgSourceRepository.insert(
                EpgSourceEntity(
                    playlistId = playlistId,
                    name = sourceName,
                    url = epgUrl,
                    isDefault = true,
                    position = 0
                )
            )
        } else {
            val target = existing.firstOrNull {
                it.name.contains("Xtream", ignoreCase = true)
            } ?: existing.firstOrNull { it.isDefault } ?: existing.first()
            epgSourceRepository.update(
                target.copy(
                    name = sourceName,
                    url = epgUrl,
                    isDefault = true
                )
            )
        }
    }

    fun deletePlaylist() {
        val playlist = existingPlaylist ?: return
        if (_saveState.value is SaveUiState.Saving) return
        _saveState.value = SaveUiState.Saving

        viewModelScope.launch {
            try {
                cancelImport(playlist.id)
                playlistRepository.deletePlaylist(playlist)
                catalogInvalidator.invalidateAll()
                _saveState.value = SaveUiState.Deleted
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al eliminar playlist", e)
                _saveState.value = SaveUiState.Error(
                    "No se pudo eliminar la lista"
                )
            }
        }
    }

    fun resetSaveState() {
        _saveState.value = SaveUiState.Idle
    }

    enum class WizardStep {
        PLAYLIST_DATA,
        CONNECTION,
        ANALYSIS,
        CATEGORIES,
        REGION
    }

    sealed class AnalysisUiState {
        data object Idle : AnalysisUiState()
        data class Running(val progress: Int, val message: String) : AnalysisUiState()
        data class Success(
            val categoryGroups: CategoryGroups,
            val selection: SelectedCategories
        ) : AnalysisUiState()
        data class Error(val message: String) : AnalysisUiState()
    }

    sealed class SaveUiState {
        data object Idle : SaveUiState()
        data object Saving : SaveUiState()
        data object Success : SaveUiState()
        data object Deleted : SaveUiState()
        data class Error(val message: String) : SaveUiState()
    }

    sealed class LoadUiState {
        data object Idle : LoadUiState()
        data object Loading : LoadUiState()
        data class Success(
            val playlist: PlaylistEntity,
            val m3uEpgUrl: String? = null
        ) : LoadUiState()
        data class Error(val message: String) : LoadUiState()
    }

    companion object {
        private const val TAG = "PlaylistWizardViewModel"
    }
}
