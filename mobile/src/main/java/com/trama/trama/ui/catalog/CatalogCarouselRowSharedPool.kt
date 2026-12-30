package com.trama.trama.ui.catalog

import android.content.Context
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.common.ScreenViewPool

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
    private val screenPool = ScreenViewPool()

    fun forContext(context: Context): RecyclerView.RecycledViewPool = screenPool.forContext(context)
}
