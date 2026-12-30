package com.trama.trama.ui.filemanager

import android.content.Context
import android.util.AttributeSet
import android.view.View.MeasureSpec
import android.widget.ScrollView
import androidx.recyclerview.widget.RecyclerView

/** Lista que mide lo que ocupa su contenido pero nunca más de [maxHeightPx] (gestor de archivos en móvil). */
class MaxHeightRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : RecyclerView(context, attrs) {
    var maxHeightPx: Int = Int.MAX_VALUE

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, capped(heightSpec, maxHeightPx))
    }
}

/** Igual que [MaxHeightRecyclerView] para el formulario con scroll. */
class MaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ScrollView(context, attrs) {
    var maxHeightPx: Int = Int.MAX_VALUE

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, capped(heightSpec, maxHeightPx))
    }
}

private fun capped(heightSpec: Int, maxPx: Int): Int {
    if (maxPx == Int.MAX_VALUE) return heightSpec
    val size = MeasureSpec.getSize(heightSpec)
    return when (MeasureSpec.getMode(heightSpec)) {
        MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST)
        else -> MeasureSpec.makeMeasureSpec(minOf(size, maxPx), MeasureSpec.AT_MOST)
    }
}
