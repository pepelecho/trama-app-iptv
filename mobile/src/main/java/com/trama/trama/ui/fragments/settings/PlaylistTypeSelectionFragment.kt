package com.trama.trama.ui.fragments.settings

import com.trama.trama.databinding.FragmentPlaylistTypeSelectionBinding
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.playlist.PlaylistFormDialog
import com.trama.trama.ui.playlist.playlistViewModel

class PlaylistTypeSelectionFragment :
    BaseFragment<FragmentPlaylistTypeSelectionBinding>(
        FragmentPlaylistTypeSelectionBinding::inflate
    ) {

    override fun initComponents() {}

    override fun initListeners() {
        val viewModel = playlistViewModel()

        binding.typeSelector.onTypeSelected = { type ->
            PlaylistFormDialog.show(
                host = this,
                viewModel = viewModel,
                type = type,
                onDismiss = { parentFragmentManager.popBackStack() }
            )
        }
    }
}
