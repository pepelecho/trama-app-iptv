package com.trama.trama.ui.playlist

import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.trama.trama.TramaApplication

fun Fragment.playlistViewModel(): PlaylistViewModel {
    val container = TramaApplication.from(requireContext()).container
    return ViewModelProvider(requireActivity(), container.playlistViewModelFactory())[
        PlaylistViewModel::class.java
    ]
}
