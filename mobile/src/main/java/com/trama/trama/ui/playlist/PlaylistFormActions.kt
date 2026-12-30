package com.trama.trama.ui.playlist

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.ui.components.PlaylistFormView

object PlaylistFormActions {

    fun save(
        form: PlaylistFormView,
        viewModel: PlaylistViewModel,
        existing: PlaylistEntity?
    ): Boolean {
        if (!form.validate()) return false

        val name = existing?.name?.takeIf { it.isNotBlank() }
            ?: form.getConnectionSummary().lineSequence().firstOrNull()?.trim().orEmpty()
                .ifBlank { "Nueva lista" }
        val playlistData = form.getPlaylist(name, existing?.id)
        val finalPlaylist = existing?.let { current ->
            playlistData.copy(
                createdAt = current.createdAt,
                position = current.position,
                enabled = current.enabled,
                selectedCategories = current.selectedCategories
            )
        } ?: playlistData

        if (existing != null) {
            viewModel.updatePlaylist(finalPlaylist)
        } else {
            viewModel.addPlaylist(finalPlaylist)
        }

        return true
    }
}
