package com.trama.trama.ui.catalog.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.ui.catalog.CatalogCategoryHeaderBinder
import com.trama.trama.ui.catalog.CatalogCarouselRowSharedPool
import com.trama.trama.ui.common.HorizontalRecyclerViewHelper
import com.trama.trama.ui.common.extensions.notifySafely
import com.trama.trama.ui.catalog.model.CatalogBrowseRow
import com.trama.trama.ui.catalog.model.CatalogItem
import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.data.repository.WatchHistoryRepository

class CatalogCategoryRowsAdapter(
    private val kind: CatalogKind,
    private val watchHistoryRepository: WatchHistoryRepository,
    var showPlaylistLabels: Boolean = false
) : RecyclerView.Adapter<CatalogCategoryRowsAdapter.RowViewHolder>() {

    private val rows = mutableListOf<CatalogBrowseRow>()

    @SuppressLint("NotifyDataSetChanged")
    fun setRows(newRows: List<CatalogBrowseRow>) {
        rows.clear()
        rows.addAll(newRows)
        notifySafely { notifyDataSetChanged() }
    }

    fun appendRows(newRows: List<CatalogBrowseRow>) {
        if (newRows.isEmpty()) return
        val start = rows.size
        rows.addAll(newRows)
        notifySafely { notifyItemRangeInserted(start, newRows.size) }
    }

    fun prependRow(row: CatalogBrowseRow) {
        rows.add(0, row)
        notifySafely {
            notifyItemInserted(0)
            if (rows.size > 1) {
                notifyItemChanged(1)
            }
        }
    }

    fun updateRow(categoryId: String, items: List<CatalogItem>) {
        val index = rows.indexOfFirst { it.categoryId == categoryId }
        if (index < 0) return
        rows[index] = rows[index].copy(items = items)
        notifySafely { notifyItemChanged(index) }
    }

    fun findRowIndex(categoryId: String): Int =
        rows.indexOfFirst { it.categoryId == categoryId }

    fun insertRowAt(index: Int, row: CatalogBrowseRow) {
        val safeIndex = index.coerceIn(0, rows.size)
        rows.add(safeIndex, row)
        notifySafely { notifyItemInserted(safeIndex) }
    }

    fun removeRow(categoryId: String) {
        val index = rows.indexOfFirst { it.categoryId == categoryId }
        if (index < 0) return
        rows.removeAt(index)
        notifySafely { notifyItemRemoved(index) }
    }

    fun rowCount(): Int = rows.size

    fun categoryIds(): Set<String> = rows.map { it.categoryId }.toSet()

    fun getRow(categoryId: String): CatalogBrowseRow? =
        rows.find { it.categoryId == categoryId }

    @SuppressLint("NotifyDataSetChanged")
    fun refreshProgressBars() {
        notifySafely { notifyDataSetChanged() }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_catalog_category_row, parent, false)
        return RowViewHolder(view)
    }

    override fun onBindViewHolder(holder: RowViewHolder, position: Int) {
        holder.bind(rows[position], showPlaylistLabels, position == 0)
    }

    override fun getItemCount(): Int = rows.size

    inner class RowViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val headerContainer: ViewGroup = itemView.findViewById(R.id.categoryHeaderContainer)
        private val carousel: RecyclerView = itemView.findViewById(R.id.categoryCarousel)
        private var boundCategoryId: String? = null

        init {
            carousel.layoutManager = LinearLayoutManager(
                itemView.context,
                LinearLayoutManager.HORIZONTAL,
                false
            ).apply { initialPrefetchItemCount = ROW_PREFETCH_ITEM_COUNT }
            // Pool compartido entre todas las filas de Catálogo (no el de Inicio: usan clases
            // de ViewHolder distintas para el mismo viewType, ver CatalogCarouselRowSharedPool),
            // en vez de un RecycledViewPool nuevo por cada fila.
            carousel.setRecycledViewPool(CatalogCarouselRowSharedPool.forContext(itemView.context))
            carousel.setItemViewCacheSize(ROW_PREFETCH_ITEM_COUNT)
            HorizontalRecyclerViewHelper.prepare(carousel)
        }

        fun bind(row: CatalogBrowseRow, showPlaylistLabel: Boolean, isFirstRow: Boolean) {
            applyContentTopInset(isFirstRow)
            headerContainer.removeAllViews()
            val header = CatalogCategoryHeaderBinder.inflate(headerContainer)
            CatalogCategoryHeaderBinder.bind(
                header = header,
                categoryTitle = row.title,
                playlistName = row.playlistName,
                showPlaylistLabel = showPlaylistLabel,
                style = CatalogCategoryHeaderBinder.Style.ROW
            )
            CatalogCategoryHeaderBinder.applyRowPadding(header)
            headerContainer.addView(header)

            // Al reciclar esta fila para una categoría distinta, el carrusel interno debe
            // volver al principio; si no, conserva el desplazamiento de la categoría anterior.
            if (boundCategoryId != row.categoryId) {
                carousel.scrollToPosition(0)
            }
            boundCategoryId = row.categoryId

            val existing = carousel.adapter as? CatalogCarouselAdapter
            if (existing != null) {
                existing.updateRow(row.title, row.categoryId, row.playlistId, row.items)
            } else {
                carousel.adapter = CatalogCarouselAdapter(
                    kind = kind,
                    categoryName = row.title,
                    categoryId = row.categoryId,
                    playlistId = row.playlistId,
                    items = row.items.toMutableList(),
                    watchHistoryRepository = watchHistoryRepository
                )
            }
        }

        private fun applyContentTopInset(isFirstRow: Boolean) {
            val layoutParams = itemView.layoutParams as ViewGroup.MarginLayoutParams
            layoutParams.topMargin = if (isFirstRow) {
                itemView.resources.getDimensionPixelSize(R.dimen.catalog_screen_top_padding)
            } else {
                0
            }
            itemView.layoutParams = layoutParams
        }
    }

    private companion object {
        private const val ROW_PREFETCH_ITEM_COUNT = 4
    }
}
