package com.trama.trama.ui.androidtv.adapter

import com.trama.trama.ui.content.model.ProgramItem
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.home.model.HomePosterItem

/** Filas del buscador en Android TV: mismas secciones que
 * [com.trama.trama.ui.fragments.SearchFragment] (móvil) -- recomendaciones sin búsqueda activa;
 * cine, series, programas y deportes con ella --, servidas por el mismo
 * [com.trama.trama.ui.fragments.SearchViewModel]. */
sealed class TvSearchSection {
    /** Identidad estable de la fila (DiffUtil): la sección, no su contenido. */
    abstract val key: String

    data class PosterRow(
        override val key: String,
        val title: String,
        val items: List<HomePosterItem>
    ) : TvSearchSection()

    data class ProgramRow(val title: String, val items: List<ProgramItem>) : TvSearchSection() {
        override val key: String get() = KEY_PROGRAMS
    }

    data class SportsRow(val title: String, val events: List<SportsEvent>) : TvSearchSection() {
        override val key: String get() = KEY_SPORTS
    }

    companion object {
        const val KEY_RECOMMENDATIONS = "recommendations"
        const val KEY_MOVIES = "movies"
        const val KEY_SERIES = "series"
        const val KEY_PROGRAMS = "programs"
        const val KEY_SPORTS = "sports"
    }
}
