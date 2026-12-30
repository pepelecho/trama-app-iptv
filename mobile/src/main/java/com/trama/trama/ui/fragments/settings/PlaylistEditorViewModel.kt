package com.trama.trama.ui.fragments.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.repository.EpgSourceRepository
import com.trama.trama.data.repository.PlaylistCatalogInvalidator
import com.trama.trama.data.repository.PlaylistRefreshJobStore
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistEditorViewModel(
    private val playlistRepository: PlaylistRepository,
    private val epgSourceRepository: EpgSourceRepository,
    private val refreshJobStore: PlaylistRefreshJobStore,
    private val catalogInvalidator: PlaylistCatalogInvalidator,
    private val enqueueImport: (Long) -> Unit
) : ViewModel() {

    private val _playlistId = MutableStateFlow<Long?>(null)

    private val _playlist = MutableStateFlow<PlaylistEntity?>(null)
    val playlist: StateFlow<PlaylistEntity?> = _playlist.asStateFlow()

    private val _epgSources = MutableStateFlow<List<EpgSourceEntity>>(emptyList())
    val epgSources: StateFlow<List<EpgSourceEntity>> = _epgSources.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    val refreshJob: StateFlow<PlaylistRefreshJobStore.JobState> = _playlistId
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(PlaylistRefreshJobStore.JobState())
            } else {
                refreshJobStore.observe(id)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = PlaylistRefreshJobStore.JobState()
        )

    fun load(playlistId: Long) {
        _playlistId.value = playlistId

        viewModelScope.launch {
            epgSourceRepository.getSourcesFlow(playlistId).collect { sources ->
                _epgSources.value = sources
            }
        }

        viewModelScope.launch {
            try {
                val playlist = playlistRepository.getPlaylistById(playlistId)
                if (playlist == null) {
                    _loadError.value = "No se encontró la lista"
                    return@launch
                }
                migrateLegacyEpgUrl(playlist)
                val loaded = playlistRepository.getPlaylistById(playlistId) ?: playlist.copy(epgUrl = null)
                _playlist.value = loaded
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al cargar playlist para editor", e)
                _loadError.value = "No se pudo cargar la lista"
            }
        }
    }

    fun reloadPlaylist() {
        val id = _playlistId.value ?: return
        viewModelScope.launch {
            _playlist.value = playlistRepository.getPlaylistById(id)
        }
    }

    fun acknowledgeRefreshResult() {
        val id = _playlistId.value ?: return
        refreshJobStore.resetPhase(id)
    }

    private suspend fun migrateLegacyEpgUrl(playlist: PlaylistEntity) {
        val legacyUrl = playlist.epgUrl?.trim().orEmpty()
        if (legacyUrl.isEmpty()) return
        val existing = epgSourceRepository.getSources(playlist.id)
        if (existing.isNotEmpty()) return

        epgSourceRepository.insert(
            EpgSourceEntity(
                playlistId = playlist.id,
                name = "EPG principal",
                url = legacyUrl,
                isDefault = true,
                position = 0
            )
        )
        playlistRepository.updatePlaylist(playlist.copy(epgUrl = null))
        _playlist.value = playlist.copy(epgUrl = null)
    }

    fun updateEpgSourceEnabled(source: EpgSourceEntity, enabled: Boolean) {
        viewModelScope.launch {
            epgSourceRepository.update(source.copy(enabled = enabled))
            catalogInvalidator.invalidateAll()
        }
    }

    fun updateEpgSourcePositions(sources: List<EpgSourceEntity>) {
        viewModelScope.launch {
            val updated = sources.mapIndexed { index, source ->
                source.copy(position = index)
            }
            epgSourceRepository.updateAll(updated)
            catalogInvalidator.invalidateAll()
        }
    }

    fun deleteEpgSource(
        source: EpgSourceEntity,
        onComplete: () -> Unit = {},
        onError: () -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                epgSourceRepository.delete(source)
                catalogInvalidator.invalidateAll()
                onComplete()
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al eliminar fuente EPG", e)
                onError()
            }
        }
    }

    /**
     * Dispara la reimportación (p. ej. al activar VOD en una lista que antes solo tenía TV) como
     * trabajo de WorkManager, igual que el asistente de alta ([enqueueImport], ver AppContainer) —
     * antes se lanzaba aquí directamente en una corrutina de `applicationScope`, que no sobrevive
     * a que Android mate el proceso ni se reintenta al reabrir la app. Para catálogos VOD grandes
     * (la fase más lenta) eso podía dejar la lista con el flag `includeVod=true` persistido pero
     * sin películas si el proceso moría a mitad de la importación (visto también al reinstalar la
     * app durante pruebas). El worker relee el estado ya persistido de la playlist, así que no
     * necesita `stored` aquí.
     */
    fun startRefresh(playlist: PlaylistEntity) {
        enqueueImport(playlist.id)
    }

    fun persistPlaylist(
        playlist: PlaylistEntity,
        stored: StoredCategorySelection,
        clearContentCache: Boolean,
        onSuccess: (PlaylistEntity) -> Unit,
        onError: () -> Unit
    ) {
        viewModelScope.launch {
            try {
                val existing = _playlist.value
                val encoded = SelectedCategoriesCodec.encode(stored)
                val toSave = playlist.copy(
                    selectedCategories = encoded,
                    lastUpdate = existing?.lastUpdate,
                    epgUrl = null
                )
                playlistRepository.updatePlaylist(toSave)
                _playlist.value = toSave
                onSuccess(toSave)
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al guardar playlist", e)
                onError()
            }
        }
    }

    fun updateAutoUpdateSettings(
        autoUpdate: Boolean,
        updateIntervalHours: Int?
    ) {
        viewModelScope.launch {
            val current = _playlist.value ?: return@launch
            if (current.autoUpdate == autoUpdate &&
                current.updateIntervalHours == updateIntervalHours
            ) {
                return@launch
            }
            val updated = current.copy(
                autoUpdate = autoUpdate,
                updateIntervalHours = updateIntervalHours
            )
            playlistRepository.updatePlaylist(updated)
            _playlist.value = updated
        }
    }

    companion object {
        private const val TAG = "PlaylistEditorViewModel"
    }
}
