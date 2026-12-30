package com.trama.trama.ui.catalog.model

import android.content.Context
import com.trama.trama.R

/** @see com.trama.trama.data.model.catalog.CatalogKind */
typealias CatalogKind = com.trama.trama.data.model.catalog.CatalogKind

fun CatalogKind.novedadesTitle(context: Context): String = when (this) {
    CatalogKind.MOVIES -> context.getString(R.string.catalog_novedades_movies)
    CatalogKind.SERIES -> context.getString(R.string.catalog_novedades_series)
}
