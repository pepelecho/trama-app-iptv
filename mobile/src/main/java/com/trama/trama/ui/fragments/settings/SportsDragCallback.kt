package com.trama.trama.ui.fragments.settings

import androidx.recyclerview.widget.RecyclerView

interface SportsDragDropListener {
    fun onItemMoved(from: Int, to: Int)
}

class SportsDragCallback(
    private val listener: SportsDragDropListener,
    private val onChanged: () -> Unit
) : androidx.recyclerview.widget.ItemTouchHelper.Callback() {

    private var movedDuringDrag = false

    override fun getMovementFlags(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder
    ): Int {
        val dragFlags = androidx.recyclerview.widget.ItemTouchHelper.UP or
            androidx.recyclerview.widget.ItemTouchHelper.DOWN
        return makeMovementFlags(dragFlags, 0)
    }

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean {
        val from = viewHolder.bindingAdapterPosition
        val to = target.bindingAdapterPosition
        if (from != RecyclerView.NO_POSITION && to != RecyclerView.NO_POSITION) {
            listener.onItemMoved(from, to)
            movedDuringDrag = true
        }
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

    override fun isLongPressDragEnabled(): Boolean = false

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        if (movedDuringDrag) {
            movedDuringDrag = false
            onChanged()
        }
    }
}
