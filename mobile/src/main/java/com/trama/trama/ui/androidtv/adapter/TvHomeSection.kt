package com.trama.trama.ui.androidtv.adapter

import com.trama.trama.ui.home.model.HomePosterItem
import com.trama.trama.ui.home.model.HomeSliderItem

/** Filas de la Home TV debajo del Hero. Título siempre resuelto a String (las filas de
 * categoría tienen título dinámico, no un recurso fijo). */
sealed class TvHomeSection {
    data class PosterRow(
        val title: String,
        val items: List<HomePosterItem>,
        /** Cabecera "Top en" + logo TMDB, igual que Home móvil. */
        val showTmdbLogo: Boolean = false
    ) : TvHomeSection()

    data class ChannelSliderRow(val items: List<HomeSliderItem>) : TvHomeSection()
}
