package com.trama.trama.ui.common

import android.content.Context
import androidx.recyclerview.widget.RecyclerView
import java.lang.ref.WeakReference

/**
 * Pool de reciclado compartido entre las filas de UNA pantalla. Una tarjeta reciclada conserva el
 * contexto de la Activity que la creó, así que un pool global acababa entregando tarjetas de una
 * Activity ya destruida y Glide cerraba la app ("You cannot start a load for a destroyed
 * activity"). Al pedirlo desde otro contexto se estrena pool y el anterior se descarta.
 */
class ScreenViewPool(private val maxCards: Int = 24) {

    private var owner: WeakReference<Context>? = null
    private var pool: RecyclerView.RecycledViewPool? = null

    fun forContext(context: Context): RecyclerView.RecycledViewPool {
        pool?.takeIf { owner?.get() === context }?.let { return it }
        return RecyclerView.RecycledViewPool().also {
            it.setMaxRecycledViews(0, maxCards)
            owner = WeakReference(context)
            pool = it
        }
    }
}
