package com.trama.trama.ui.androidtv.adapter

import androidx.recyclerview.widget.RecyclerView

/**
 * Pool compartido para las filas horizontales de tarjetas de Home TV — mismo patrón que
 * [com.trama.trama.ui.catalog.CategoryRowSharedPool] (móvil), pero separado para no mezclar
 * vistas de tamaños distintos entre plataformas.
 */
object TvRowSharedPool {
    val pool: RecyclerView.RecycledViewPool = RecyclerView.RecycledViewPool().apply {
        setMaxRecycledViews(0, 24)
    }
}
