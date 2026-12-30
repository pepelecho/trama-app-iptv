package com.trama.trama.ui.player.sleep

import android.content.Context
import com.trama.trama.R

/** Duraciones del temporizador en formato corto: "45 min", "1 h 30 min", "2 h", "menos de 1 min". */
object SleepTimerFormat {

    /**
     * Cuenta atrás que cambia cada segundo ("1:12:05", "42:05", "0:09") para lo que el usuario ve
     * correr en el menú. Redondea hacia arriba al segundo, como el aviso de los últimos 60 s.
     */
    fun countdown(ms: Long): String {
        val totalSeconds = ((ms.coerceAtLeast(0L) + 999L) / 1000L).toInt()
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(java.util.Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.ROOT, "%d:%02d", minutes, seconds)
        }
    }

    /** Redondea hacia arriba al minuto: con 42 min 10 s quedan "43 min", nunca "0 min" con algo pendiente. */
    fun duration(context: Context, ms: Long): String {
        if (ms < 60_000L) return context.getString(R.string.player_sleep_timer_duration_less_minute)
        val totalMinutes = ((ms + 59_999L) / 60_000L).toInt()
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours == 0 -> context.getString(R.string.player_sleep_timer_duration_m, minutes)
            minutes == 0 -> context.getString(R.string.player_sleep_timer_duration_h, hours)
            else -> context.getString(R.string.player_sleep_timer_duration_hm, hours, minutes)
        }
    }
}
