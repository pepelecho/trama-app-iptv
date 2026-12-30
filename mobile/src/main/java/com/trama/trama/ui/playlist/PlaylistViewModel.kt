package com.trama.trama.ui.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.repository.PlaylistCatalogInvalidator
import com.trama.trama.data.repository.PlaylistRefreshJobStore
import com.trama.trama.data.repository.PlaylistRepository
import kotlinx.coroutines.launch

class PlaylistViewModel(
    private val repository: PlaylistRepository,
    private val catalogInvalidator: PlaylistCatalogInvalidator,
    private val refreshJobStore: PlaylistRefreshJobStore
) : ViewModel() {

    val playlists = repository.getPlaylists().asLiveData()

    fun addPlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            val position = repository.getNextPosition()
            repository.insertPlaylist(playlist.copy(position = position))
            catalogInvalidator.invalidateAll()
        }
    }

    fun updatePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            val previous = repository.getPlaylistById(playlist.id) ?: return@launch
            repository.updatePlaylist(playlist)
            if (!playlist.enabled) {
                refreshJobStore.cancelRefresh(playlist.id)
            }
            if (previous.enabled != playlist.enabled ||
                previous.includeTv != playlist.includeTv ||
                previous.includeLive != playlist.includeLive ||
                previous.includeVod != playlist.includeVod ||
                previous.selectedCategories != playlist.selectedCategories
            ) {
                catalogInvalidator.invalidateAll()
            }
        }
    }

    fun deletePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            refreshJobStore.cancelRefresh(playlist.id)
            repository.deletePlaylist(playlist)
            catalogInvalidator.invalidateAll()
        }
    }

    fun updatePositions(playlists: List<PlaylistEntity>) {
        viewModelScope.launch {
            val updatedList = playlists.mapIndexed { index, playlist ->
                playlist.copy(position = index)
            }
            repository.updateAllPlaylists(updatedList)
            catalogInvalidator.invalidateAll()
        }
    }
}
