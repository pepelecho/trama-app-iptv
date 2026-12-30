package com.trama.trama.ui.home.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.common.extensions.notifySafely
import com.trama.trama.ui.home.HomeCategoryRowBinder
import com.trama.trama.ui.home.model.HomeCatalogSection

class HomeCategoryRowsAdapter(
    private val watchHistoryRepository: WatchHistoryRepository
) : RecyclerView.Adapter<HomeCategoryRowsAdapter.RowViewHolder>() {

    private val sections = mutableListOf<HomeCatalogSection>()

    init {
        setHasStableIds(true)
    }

    fun submitSections(newSections: List<HomeCatalogSection>) {
        val oldSize = sections.size
        sections.clear()
        sections.addAll(newSections)
        notifySafely {
            when {
                oldSize == 0 && newSections.isNotEmpty() ->
                    notifyItemRangeInserted(0, newSections.size)
                oldSize > 0 && newSections.isEmpty() ->
                    notifyItemRangeRemoved(0, oldSize)
                oldSize == newSections.size ->
                    notifyItemRangeChanged(0, newSections.size)
                else -> {
                    notifyItemRangeRemoved(0, oldSize)
                    if (newSections.isNotEmpty()) {
                        notifyItemRangeInserted(0, newSections.size)
                    }
                }
            }
        }
    }

    fun appendSections(newSections: List<HomeCatalogSection>) {
        if (newSections.isEmpty()) return
        val start = sections.size
        sections.addAll(newSections)
        notifySafely {
            notifyItemRangeInserted(start, newSections.size)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun refreshProgressBars() {
        notifySafely { notifyDataSetChanged() }
    }

    override fun getItemId(position: Int): Long = stableIdFor(sections[position])

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_catalog_category_row, parent, false)
        return RowViewHolder(view)
    }

    override fun onBindViewHolder(holder: RowViewHolder, position: Int) {
        holder.bind(sections[position])
    }

    override fun onViewRecycled(holder: RowViewHolder) {
        holder.recycle()
    }

    override fun getItemCount(): Int = sections.size

    inner class RowViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private var boundSectionId: Long? = null

        fun bind(section: HomeCatalogSection) {
            boundSectionId = stableIdFor(section)
            HomeCategoryRowBinder.bind(itemView, section, watchHistoryRepository)
        }

        fun recycle() {
            boundSectionId = null
            HomeCategoryRowBinder.recycle(itemView)
        }
    }

    companion object {
        private fun stableIdFor(section: HomeCatalogSection): Long {
            var result = section.kind.name.hashCode().toLong()
            result = 31 * result + section.categoryId.hashCode()
            result = 31 * result + (section.playlistId?.hashCode()?.toLong() ?: 0L)
            return result
        }

    }
}
