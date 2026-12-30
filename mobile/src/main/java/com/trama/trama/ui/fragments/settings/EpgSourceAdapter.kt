package com.trama.trama.ui.fragments.settings

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.databinding.ItemEpgSourceBinding

class EpgSourceAdapter(
    private val onClick: (EpgSourceEntity) -> Unit,
    private val onToggleEnabled: (EpgSourceEntity, Boolean) -> Unit,
    private val onDelete: (EpgSourceEntity) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : RecyclerView.Adapter<EpgSourceAdapter.ViewHolder>() {

    private val sources = mutableListOf<EpgSourceEntity>()
    private var dragInProgress = false
    private var pendingExternalSources: List<EpgSourceEntity>? = null

    val currentList: List<EpgSourceEntity>
        get() = sources.toList()

    fun submitSources(items: List<EpgSourceEntity>) {
        if (dragInProgress) {
            pendingExternalSources = items
            return
        }
        applySources(items)
    }

    fun onDragStarted() {
        dragInProgress = true
        pendingExternalSources = null
    }

    fun onDragFinished() {
        dragInProgress = false
        pendingExternalSources?.let { pending ->
            pendingExternalSources = null
            applySources(pending)
        }
    }

    fun onItemMove(fromPosition: Int, toPosition: Int): List<EpgSourceEntity> {
        if (fromPosition == toPosition ||
            fromPosition !in sources.indices ||
            toPosition !in sources.indices
        ) {
            return currentList
        }
        val moved = sources.removeAt(fromPosition)
        sources.add(toPosition, moved)
        notifyItemMoved(fromPosition, toPosition)
        return currentList
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun applySources(items: List<EpgSourceEntity>) {
        if (sources == items) return
        sources.clear()
        sources.addAll(items)
        notifyDataSetChanged()
    }

    inner class ViewHolder(
        private val binding: ItemEpgSourceBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(source: EpgSourceEntity) {
            binding.tvName.text = source.name
            binding.tvSubtitle.text = source.url
            binding.tvSubtitle.visibility = android.view.View.VISIBLE

            binding.swEnabled.setOnCheckedChangeListener(null)
            binding.swEnabled.isChecked = source.enabled
            binding.swEnabled.setOnCheckedChangeListener { _, isChecked ->
                onToggleEnabled(source, isChecked)
            }

            binding.root.setOnClickListener { onClick(source) }

            binding.btnRemove.setOnClickListener {
                onDelete(source)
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
        val binding = ItemEpgSourceBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(sources[position])
    }

    override fun getItemCount(): Int = sources.size
}
