package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R

object EpgCacheRetentionOptions {

    val DAYS: List<Int> = (1..30).toList()

    fun labels(context: Context): List<String> = DAYS.map { days ->
        context.resources.getQuantityString(R.plurals.editor_epg_cache_days, days, days)
    }

    fun indexOf(hours: Int): Int {
        if (hours <= 0) return defaultIndex()
        val days = (hours / 24.0).roundToDays().coerceIn(DAYS.first(), DAYS.last())
        return DAYS.indexOf(days).takeIf { it >= 0 } ?: defaultIndex()
    }

    fun hoursAt(index: Int): Int {
        val days = DAYS.getOrNull(index) ?: DEFAULT_DAYS
        return days * HOURS_PER_DAY
    }

    fun defaultIndex(): Int = DAYS.indexOf(DEFAULT_DAYS)

    const val DEFAULT_DAYS = 7

    private const val HOURS_PER_DAY = 24

    private fun Double.roundToDays(): Int = kotlin.math.round(this).toInt()
}
