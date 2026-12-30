package com.trama.trama.ui.androidtv.catalog

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/**
 * ScrollView con alto máximo: el diálogo de sinopsis se ajusta al texto si es corto y, si es
 * largo, se queda en [maxHeightPx] y el resto se alcanza desplazando con ↑/↓.
 */
class TvMaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ScrollView(context, attrs) {

    var maxHeightPx: Int = (280 * resources.displayMetrics.density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST))
    }
}
