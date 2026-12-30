package com.trama.trama.ui.androidtv.adapter

import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.ui.content.model.SportsCardItem
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.home.model.HomeSliderItem

/** Filas de la pantalla de Deportes en Android TV: mismas secciones que
 * [com.trama.trama.ui.fragments.SportsFragment] (móvil), servidas por el mismo
 * [com.trama.trama.ui.fragments.SportsViewModel] / [com.trama.trama.data.repository.SportsRepository]. */
sealed class TvSportsSection {
    data class ChannelSliderRow(val items: List<HomeSliderItem>) : TvSportsSection()

    data class EventRow(
        val title: String,
        val events: List<SportsEvent>,
        val seeMoreFilter: SportsListFilter,
        val seeMoreFilterValue: String? = null,
        /** Aviso bajo el título, p. ej. "los horarios son orientativos" en la fila "En directo"
         * (mismo texto que [com.trama.trama.ui.fragments.SportsFragment], ver
         * `R.string.sports_live_schedule_notice`). `null` = sin aviso. */
        val notice: String? = null
    ) : TvSportsSection()

    data class CardRow(
        val title: String,
        val items: List<SportsCardItem>,
        val filter: SportsListFilter
    ) : TvSportsSection()
}
