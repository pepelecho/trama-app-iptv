package com.trama.trama.core.constants



object UiConstants {

    const val POSTER_WIDTH_DP = 161

    /** Alto de referencia del póster vertical en `movie_item.xml` (161×226 dp). */
    const val POSTER_HEIGHT_DP = 226

    const val POSTER_HORIZONTAL_PADDING_DP = 8

    /** Ancho útil de la barra dentro del póster (161dp − 8dp de padding por lado). */

    const val POSTER_PROGRESS_BAR_MAX_WIDTH_DP = POSTER_WIDTH_DP - POSTER_HORIZONTAL_PADDING_DP * 2

    const val SEASON_TAB_SELECTED_COLOR = "#50C878"

    const val SEASON_TAB_UNSELECTED_ALPHA = 0.6f

}

