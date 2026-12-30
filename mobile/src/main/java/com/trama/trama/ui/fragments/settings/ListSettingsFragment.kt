package com.trama.trama.ui.fragments.settings

import android.view.View
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.databinding.FragmentSettingsListsBinding
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.fragments.SettingsFragment
import com.trama.trama.ui.playlist.PlaylistAdapter
import com.trama.trama.ui.playlist.PlaylistViewModel

class ListSettingsFragment :
    BaseFragment<FragmentSettingsListsBinding>(
        FragmentSettingsListsBinding::inflate
    ) {

    private lateinit var viewModel: PlaylistViewModel
    private lateinit var adapter: PlaylistAdapter
    private var itemTouchHelper: ItemTouchHelper? = null

    override fun initComponents() {
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.playlistViewModelFactory()
        )[PlaylistViewModel::class.java]

        adapter = PlaylistAdapter(
            onClick = { playlist -> openPlaylistEditor(playlist) },
            onToggleEnabled = { playlist, isEnabled ->
                viewModel.updatePlaylist(playlist.copy(enabled = isEnabled))
            },
            onStartDrag = { viewHolder ->
                itemTouchHelper?.startDrag(viewHolder)
            }
        )
    }

    override fun initListeners() {
        viewModel.playlists.observe(viewLifecycleOwner) { playlists ->
            adapter.submitList(playlists)

            val isEmpty = playlists.isEmpty()
            binding.rvPlaylists.visibility = if (isEmpty) View.GONE else View.VISIBLE
            binding.emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        }

        binding.btnAddPlaylist.setOnClickListener { openAddPlaylistWizard() }
        binding.btnEmptyAdd.setOnClickListener { openAddPlaylistWizard() }
    }

    override fun initUi() {
        binding.rvPlaylists.apply {
            adapter = this@ListSettingsFragment.adapter
            layoutManager = LinearLayoutManager(requireContext())
        }
        setupDragAndDrop()
    }

    private fun setupDragAndDrop() {
        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                adapter.onItemMove(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                viewModel.updatePositions(adapter.currentList)
            }
        }
        itemTouchHelper = ItemTouchHelper(callback)
        itemTouchHelper?.attachToRecyclerView(binding.rvPlaylists)
    }

    private fun openAddPlaylistWizard() {
        (requireParentFragment() as SettingsFragment).openAddPlaylistWizard()
    }

    private fun openPlaylistEditor(playlist: PlaylistEntity) {
        (requireParentFragment() as SettingsFragment).openPlaylistEditor(playlist.id)
    }
}
