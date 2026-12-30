package com.trama.trama.ui.common

import android.content.Context
import android.util.DisplayMetrics
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * Snap por tarjeta completa con animación un poco más rápida que [PagerSnapHelper].
 */
class FastPagerSnapHelper(
    private val millisecondsPerInch: Float = DEFAULT_MILLISECONDS_PER_INCH
) : PagerSnapHelper() {

    private var scrollerContext: Context? = null

    override fun attachToRecyclerView(recyclerView: RecyclerView?) {
        scrollerContext = recyclerView?.context
        super.attachToRecyclerView(recyclerView)
    }

    override fun createScroller(layoutManager: RecyclerView.LayoutManager): RecyclerView.SmoothScroller? {
        val context = scrollerContext ?: return null
        if (layoutManager !is RecyclerView.SmoothScroller.ScrollVectorProvider) return null
        return object : LinearSmoothScroller(context) {
            override fun calculateSpeedPerPixel(displayMetrics: DisplayMetrics): Float {
                return millisecondsPerInch / displayMetrics.densityDpi
            }
        }
    }

    companion object {
        private const val DEFAULT_MILLISECONDS_PER_INCH = 70f
    }
}
