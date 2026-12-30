package com.trama.trama.ui.player.osd

import android.content.Context
import com.trama.trama.R
import com.trama.trama.ui.player.sleep.AppSleepTimer
import com.trama.trama.ui.player.sleep.SleepTimerFormat

/**
 * Menú del temporizador de autoapagado (reproductor en directo y VOD). El estado es el de
 * [AppSleepTimer], común a toda la app: la opción activa lleva al lado lo que queda
 * ("1 hora · quedan 42:05"), que los reproductores refrescan cada segundo mientras el menú está abierto.
 */
object PlayerSleepTimerMenuOptions {

    private const val OFF = -2

    private val MINUTE_OPTIONS = listOf(
        15 to R.string.player_sleep_timer_15,
        30 to R.string.player_sleep_timer_30,
        45 to R.string.player_sleep_timer_45,
        60 to R.string.player_sleep_timer_60,
        90 to R.string.player_sleep_timer_90,
        120 to R.string.player_sleep_timer_120,
        180 to R.string.player_sleep_timer_180,
        240 to R.string.player_sleep_timer_240
    )

    fun options(context: Context, includeEndOfPlayback: Boolean): List<PlayerTrackOption> {
        val currentMinutes = AppSleepTimer.selectedMinutes()
        val entries = buildList {
            add(OFF to R.string.player_sleep_timer_off)
            addAll(MINUTE_OPTIONS)
            if (includeEndOfPlayback) {
                add(AppSleepTimer.END_OF_PLAYBACK to R.string.player_sleep_timer_end_playback)
            }
        }
        return entries.map { (minutes, labelRes) ->
            val selected = when (minutes) {
                OFF -> currentMinutes == null
                else -> minutes == currentMinutes
            }
            var label = context.getString(labelRes)
            val remaining = AppSleepTimer.remainingMs()
            if (selected && minutes > 0 && remaining != null) {
                label += "  ·  " + context.getString(
                    R.string.player_sleep_timer_remaining,
                    SleepTimerFormat.countdown(remaining)
                )
            }
            PlayerTrackOption(id = minutes, label = label, isSelected = selected)
        }
    }

    fun resolveMinutes(optionId: Int): Int? = when (optionId) {
        OFF -> null
        AppSleepTimer.END_OF_PLAYBACK -> AppSleepTimer.END_OF_PLAYBACK
        else -> optionId
    }

    /** Fila del panel de ajustes: "Temporizador de autoapagado · 42:05" mientras cuenta. */
    fun settingsRowLabel(context: Context): String {
        val base = context.getString(R.string.player_sleep_timer)
        val remaining = AppSleepTimer.remainingMs()
        return when {
            remaining != null -> "$base  ·  ${SleepTimerFormat.countdown(remaining)}"
            AppSleepTimer.selectedMinutes() == AppSleepTimer.END_OF_PLAYBACK ->
                "$base  ·  ${context.getString(R.string.player_sleep_timer_end_playback)}"
            else -> base
        }
    }

    /** Aviso al elegir una opción (común a los dos reproductores). */
    fun confirmationText(context: Context, minutes: Int): String =
        context.getString(R.string.player_sleep_timer_set_duration, SleepTimerFormat.duration(context, minutes * 60_000L))
}
