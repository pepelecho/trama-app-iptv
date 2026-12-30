package com.trama.trama.ui.catalog

import android.content.Context
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.common.ScreenViewPool

/** Pool compartido para carruseles horizontales de pósters (reduce memoria y jank). */
object CategoryRowSharedPool {
    private val screenPool = ScreenViewPool()

    fun forContext(context: Context): RecyclerView.RecycledViewPool = screenPool.forContext(context)
}
