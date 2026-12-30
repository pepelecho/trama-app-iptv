package com.trama.trama.ui.player.osd

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatSeekBar

/**
 * SeekBar de catch-up acotada al programa actual.
 * La navegación entre programas se hace con los botones laterales, no arrastrando.
 */
class CatchupProgramSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    fun syncProgramState(positionMs: Long, durationMs: Long) {
        max = durationMs.coerceAtLeast(0L).toInt().coerceAtLeast(1)
        progress = positionMs.toInt().coerceIn(0, max)
    }
}
