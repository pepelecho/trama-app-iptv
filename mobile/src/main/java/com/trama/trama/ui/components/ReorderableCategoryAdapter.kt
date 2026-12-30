package com.trama.trama.ui.components

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.databinding.ItemReorderableCategoryBinding
import java.util.Collections

data class ReorderableCategoryItem(
    val id: String,
    val name: String,
    var selected: Boolean = true
)

class ReorderableCategoryAdapter(
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
    private val onSelectionChanged: (ReorderableCategoryItem) -> Unit,
    private val onOrderChanged: () -> Unit = {}
) : ListAdapter<ReorderableCategoryItem, ReorderableCategoryAdapter.ViewHolder>(DiffCallback()) {

    inner class ViewHolder(
        private val binding: ItemReorderableCategoryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(item: ReorderableCategoryItem) {
            binding.cbCategory.text = item.name
            binding.cbCategory.setOnCheckedChangeListener(null)
            binding.cbCategory.isChecked = item.selected
            binding.cbCategory.setOnCheckedChangeListener { _, isChecked ->
                item.selected = isChecked
                onSelectionChanged(item)
            }
            binding.ivDrag.contentDescription =
                binding.root.context.getString(R.string.category_drag_handle)
            binding.ivDrag.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag(this)
                }
                false
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemReorderableCategoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    fun onItemMove(fromPosition: Int, toPosition: Int) {
        if (fromPosition == toPosition) return
        val updated = currentList.toMutableList()
        Collections.swap(updated, fromPosition, toPosition)
        submitList(updated)
    }

    fun onDragCompleted() {
        onOrderChanged()
    }

    fun currentItems(): List<ReorderableCategoryItem> = currentList

    private class DiffCallback : DiffUtil.ItemCallback<ReorderableCategoryItem>() {
        override fun areItemsTheSame(
            oldItem: ReorderableCategoryItem,
            newItem: ReorderableCategoryItem
        ) = oldItem.id == newItem.id

        override fun areContentsTheSame(
            oldItem: ReorderableCategoryItem,
            newItem: ReorderableCategoryItem
        ) = oldItem == newItem
    }
}

class CategoryDragCallback(
    private val adapter: ReorderableCategoryAdapter
) : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean {
        adapter.onItemMove(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        adapter.onDragCompleted()
    }
}
