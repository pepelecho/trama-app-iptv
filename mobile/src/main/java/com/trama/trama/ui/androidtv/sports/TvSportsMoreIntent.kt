package com.trama.trama.ui.androidtv.sports

import android.content.Context
import android.content.Intent
import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.ui.content.model.SportsCardItem

/** Intent para abrir el "ver más" de una fila de Deportes en TV: de eventos ([create]) o de
 * tarjetas de torneo/deporte ([createForCards]). */
object TvSportsMoreIntent {
    const val EXTRA_FILTER = "sports_more_filter"
    const val EXTRA_FILTER_VALUE = "sports_more_filter_value"
    const val EXTRA_TITLE = "sports_more_title"

    /** Solo en el modo tarjetas: textos de las tarjetas a mostrar y su tipo ("torneo"/"deporte"). */
    const val EXTRA_CARD_TEXTS = "sports_more_card_texts"
    const val EXTRA_CARD_TYPE = "sports_more_card_type"

    fun create(
        context: Context,
        filter: SportsListFilter,
        title: String,
        filterValue: String? = null
    ): Intent = Intent(context, TvSportsMoreActivity::class.java).apply {
        putExtra(EXTRA_FILTER, filter.name)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_FILTER_VALUE, filterValue)
    }

    /** «Más» de Torneos / Deportes: la rejilla muestra las mismas tarjetas que la fila (ya
     * cargadas: se pasan tal cual, sin otra consulta) y al pulsar una abre sus eventos. */
    fun createForCards(
        context: Context,
        title: String,
        cards: List<SportsCardItem>
    ): Intent = Intent(context, TvSportsMoreActivity::class.java).apply {
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_CARD_TYPE, cards.firstOrNull()?.type.orEmpty())
        putStringArrayListExtra(EXTRA_CARD_TEXTS, ArrayList(cards.map { it.value }))
    }
}
