package com.trama.trama.ui.catalog

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.trama.trama.R

object CatalogCategoryHeaderBinder {

    enum class Style {
        ROW,
        TOOLBAR
    }

    fun inflate(parent: ViewGroup): View {
        return LayoutInflater.from(parent.context)
            .inflate(R.layout.view_catalog_category_header, parent, false)
    }

    fun bind(
        header: View,
        categoryTitle: String,
        playlistName: String?,
        showPlaylistLabel: Boolean,
        style: Style = Style.ROW
    ) {
        val context = header.context
        val titleView = header.findViewById<TextView>(R.id.categoryTitle)
        val separatorView = header.findViewById<TextView>(R.id.playlistSeparator)
        val playlistView = header.findViewById<TextView>(R.id.playlistLabel)

        applyStyle(context, titleView, playlistView, style)

        titleView.text = categoryTitle

        if (showPlaylistLabel && !playlistName.isNullOrBlank()) {
            separatorView.visibility = View.VISIBLE
            playlistView.visibility = View.VISIBLE
            playlistView.text = playlistName
        } else {
            separatorView.visibility = View.GONE
            playlistView.visibility = View.GONE
            playlistView.text = null
        }
    }

    fun applyRowPadding(header: View) {
        val horizontal = header.resources.getDimensionPixelSize(R.dimen.form_field_spacing)
        val top = header.resources.getDimensionPixelSize(R.dimen.catalog_category_row_padding_top)
        header.setPadding(horizontal, top, horizontal, horizontal / 2)
    }

    private fun applyStyle(
        context: Context,
        titleView: TextView,
        playlistView: TextView,
        style: Style
    ) {
        when (style) {
            Style.ROW -> {
                titleView.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    context.resources.getDimension(R.dimen.catalog_category_title_text_size)
                )
                playlistView.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    context.resources.getDimension(R.dimen.catalog_category_playlist_text_size)
                )
            }
            Style.TOOLBAR -> {
                titleView.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    context.resources.getDimension(R.dimen.catalog_category_toolbar_title_text_size)
                )
                playlistView.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    context.resources.getDimension(R.dimen.catalog_category_toolbar_playlist_text_size)
                )
            }
        }
    }
}
