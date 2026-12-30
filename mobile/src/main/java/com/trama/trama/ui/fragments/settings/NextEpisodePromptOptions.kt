package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig

/**
 * "Aviso de siguiente capítulo": con cuánta antelación al final del capítulo aparece
 * "Reproducir siguiente capítulo" en el reproductor. 0 = desactivado.
 */
object NextEpisodePromptOptions {

    /** Segundos: desactivado, 15/30/45 s y de 1 a 5 minutos de medio en medio. */
    val SECONDS: List<Int> = listOf(0, 15, 30, 45, 60, 90, 120, 150, 180, 210, 240, 270, 300)

    fun labels(context: Context): List<String> = SECONDS.map { label(context, it) }

    fun indexOf(seconds: Int): Int {
        val index = SECONDS.indexOf(seconds)
        return if (index >= 0) index else SECONDS.indexOf(AppConfig.DEFAULT_NEXT_EPISODE_PROMPT_SECONDS)
    }

    fun secondsAt(index: Int): Int =
        SECONDS.getOrElse(index) { AppConfig.DEFAULT_NEXT_EPISODE_PROMPT_SECONDS }

    private fun label(context: Context, seconds: Int): String {
        val minutes = seconds / 60
        val half = seconds % 60 == 30
        return when {
            seconds <= 0 -> context.getString(R.string.playback_next_episode_prompt_off)
            minutes == 0 -> context.getString(R.string.playback_next_episode_prompt_seconds, seconds)
            minutes == 1 && half -> context.getString(R.string.playback_next_episode_prompt_minute_half)
            half -> context.getString(R.string.playback_next_episode_prompt_minutes_half, minutes)
            minutes == 1 -> context.getString(R.string.playback_next_episode_prompt_minute)
            else -> context.getString(R.string.playback_next_episode_prompt_minutes, minutes)
        }
    }
}
