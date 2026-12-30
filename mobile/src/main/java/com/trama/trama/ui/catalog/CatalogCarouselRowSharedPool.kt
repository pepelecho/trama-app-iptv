package com.trama.trama.ui.catalog

import androidx.recyclerview.widget.RecyclerView

/**
 * Pool compartido entre todas las filas horizontales de Catálogo (`CatalogCarouselAdapter`).
 *
 * Deliberadamente distinto de [CategoryRowSharedPool]: aunque ambos reciclan vistas inflando
 * el mismo layout (`movie_item.xml`) con `viewType` 0, [CategoryRowSharedPool] lo comparten la
 * lista exterior de Inicio y `HomePosterAdapter`, y un `RecyclerView.RecycledViewPool` recicla
 * por `viewType` sin distinguir de qué adaptador viene la vista. Compartir el mismo pool entre
 * `HomePosterAdapter` y `CatalogCarouselAdapter` (dos clases de ViewHolder distintas para el
 * mismo `viewType`) provoca un `ClassCastException` al reciclar entre pantallas.
 */
object CatalogCarouselRowSharedPool {
    val pool: RecyclerView.RecycledViewPool = RecyclerView.RecycledViewPool().apply {
        setMaxRecycledViews(0, 24)
    }
}
