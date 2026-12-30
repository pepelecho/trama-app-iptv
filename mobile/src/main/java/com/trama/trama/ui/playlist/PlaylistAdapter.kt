package com.trama.trama.ui.playlist

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.databinding.ItemPlaylistBinding
import java.util.Collections

class PlaylistAdapter(
    private val onClick: (PlaylistEntity) -> Unit,
    private val onToggleEnabled: (PlaylistEntity, Boolean) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : ListAdapter<PlaylistEntity, PlaylistAdapter.ViewHolder>(PlaylistDiffCallback()) {

    inner class ViewHolder(
        private val binding: ItemPlaylistBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(playlist: PlaylistEntity) {
            binding.tvName.text = playlist.name
            binding.tvType.text = playlist.type.name
            
            binding.swEnabled.setOnCheckedChangeListener(null)
            binding.swEnabled.isChecked = playlist.enabled
            binding.swEnabled.setOnCheckedChangeListener { _, isChecked ->
                onToggleEnabled(playlist, isChecked)
            }

            binding.root.setOnClickListener {
                onClick(playlist)
            }

            binding.ivDrag.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag(this)
                }
                false
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemPlaylistBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    fun onItemMove(fromPosition: Int, toPosition: Int): List<PlaylistEntity> {
        val newList = currentList.toMutableList()
        Collections.swap(newList, fromPosition, toPosition)
        submitList(newList)
        return newList
    }

    class PlaylistDiffCallback : DiffUtil.ItemCallback<PlaylistEntity>() {
        override fun areItemsTheSame(oldItem: PlaylistEntity, newItem: PlaylistEntity): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: PlaylistEntity, newItem: PlaylistEntity): Boolean {
            return oldItem == newItem
        }
    }
}
