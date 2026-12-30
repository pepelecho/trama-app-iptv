package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R

object EpgTimeShiftOptions {

    /** Desfase en minutos respecto a la hora del EPG. */
    val MINUTES: List<Int> = listOf(
        -180, -120, -90, -60, -30,
        0,
        30, 60, 90, 120, 150, 180
    )

    fun labels(context: Context): List<String> = MINUTES.map { minutes ->
        when (minutes) {
            0 -> context.getString(R.string.editor_epg_timeshift_none)
            else -> context.getString(
                if (minutes > 0) R.string.editor_epg_timeshift_positive else R.string.editor_epg_timeshift_negative,
                formatOffset(minutes)
            )
        }
    }

    fun indexOf(minutes: Int): Int {
        val index = MINUTES.indexOf(minutes)
        return if (index >= 0) index else defaultIndex()
    }

    fun minutesAt(index: Int): Int = MINUTES.getOrNull(index) ?: 0

    fun defaultIndex(): Int = MINUTES.indexOf(0).coerceAtLeast(0)

    private fun formatOffset(totalMinutes: Int): String {
        val absMinutes = kotlin.math.abs(totalMinutes)
        val hours = absMinutes / 60
        val minutes = absMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> "$hours h $minutes min"
            hours > 0 -> "$hours h"
            else -> "$minutes min"
        }
    }
}
