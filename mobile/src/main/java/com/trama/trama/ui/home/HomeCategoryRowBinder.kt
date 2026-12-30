package com.trama.trama.ui.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.core.util.findFragmentActivity
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.CatalogCategoryHeaderBinder
import com.trama.trama.ui.catalog.CategoryRowSharedPool
import com.trama.trama.ui.common.HorizontalRecyclerViewHelper
import com.trama.trama.ui.home.adapter.HomePosterAdapter
import com.trama.trama.ui.home.model.HomeCatalogSection

object HomeCategoryRowBinder {

    private const val ROW_PREFETCH_ITEM_COUNT = 4

    fun inflate(parent: ViewGroup): View {
        return LayoutInflater.from(parent.context)
            .inflate(R.layout.item_catalog_category_row, parent, false)
    }

    fun bind(rowView: View, section: HomeCatalogSection, watchHistoryRepository: WatchHistoryRepository) {
        val headerContainer = rowView.findViewById<ViewGroup>(R.id.categoryHeaderContainer)
        val carousel = rowView.findViewById<RecyclerView>(R.id.categoryCarousel)

        if (carousel.layoutManager == null) {
            carousel.layoutManager = LinearLayoutManager(
                rowView.context,
                LinearLayoutManager.HORIZONTAL,
                false
            ).apply { initialPrefetchItemCount = ROW_PREFETCH_ITEM_COUNT }
            carousel.setRecycledViewPool(CategoryRowSharedPool.forContext(rowView.context))
            carousel.setItemViewCacheSize(ROW_PREFETCH_ITEM_COUNT)
        }
        HorizontalRecyclerViewHelper.prepare(carousel)

        // Al reciclar esta fila para una sección distinta, el carrusel debe volver al principio;
        // si no, conserva el desplazamiento de la sección anterior que ocupaba esta misma vista.
        val rowKey = "${section.categoryId}:${section.playlistId}"
        if (carousel.getTag(R.id.category_row_bound_key) != rowKey) {
            carousel.scrollToPosition(0)
            carousel.setTag(R.id.category_row_bound_key, rowKey)
        }

        headerContainer.removeAllViews()
        val header = CatalogCategoryHeaderBinder.inflate(headerContainer)
        CatalogCategoryHeaderBinder.bind(
            header = header,
            categoryTitle = section.title,
            playlistName = section.playlistName,
            showPlaylistLabel = section.showPlaylistLabel,
            style = CatalogCategoryHeaderBinder.Style.ROW
        )
        CatalogCategoryHeaderBinder.applyRowPadding(header)
        headerContainer.addView(header)

        val rowItems = HomePosterMapper.withMoreTile(
            section.items,
            section.kind,
            section.categoryId,
            section.title,
            section.playlistId
        )
        val adapter = carousel.adapter as? HomePosterAdapter
        if (adapter == null) {
            carousel.adapter = HomePosterAdapter(rowItems, watchHistoryRepository)
        } else {
            adapter.submitItems(rowItems)
            adapter.refreshProgressBars()
        }
    }

    fun recycle(rowView: View) {
        val headerContainer = rowView.findViewById<ViewGroup>(R.id.categoryHeaderContainer)
        val carousel = rowView.findViewById<RecyclerView>(R.id.categoryCarousel)
        (carousel.adapter as? HomePosterAdapter)?.submitItems(emptyList())
        headerContainer.removeAllViews()
        // Ver PosterCardBinder.bind(): un relanzamiento de Activity (rotación) puede destruirla
        // justo cuando el RecyclerView del feed recicla esta fila — Glide.with() sobre una
        // Activity ya destruida lanza IllegalArgumentException.
        val activity = rowView.context.findFragmentActivity()
        if (activity == null || (!activity.isDestroyed && !activity.isFinishing)) {
            for (index in 0 until carousel.childCount) {
                val child = carousel.getChildAt(index)
                val image = child.findViewById<ImageView>(R.id.movie_image)
                Glide.with(rowView).clear(image)
            }
        }
    }
}
