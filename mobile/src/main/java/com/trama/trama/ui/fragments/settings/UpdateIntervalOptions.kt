package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.repository.PlaylistUpdatePolicy

/**
 * Opciones del desplegable "Intervalo de actualización" de una lista.
 * [PlaylistUpdatePolicy.ON_APP_OPEN_HOURS] es "Actualizar al abrir la app" (antes un interruptor
 * aparte); va justo debajo de "Ninguno" y NO es la predeterminada ([DEFAULT_HOURS]).
 */
object UpdateIntervalOptions {

    val HOURS: List<Int?> = listOf(
        null, PlaylistUpdatePolicy.ON_APP_OPEN_HOURS, 2, 4, 8, 16, 24, 48, 72, 96, 120, 144, 168
    )

    fun labels(context: Context): List<String> = HOURS.map { hours ->
        when (hours) {
            null -> context.getString(R.string.editor_update_interval_none)
            PlaylistUpdatePolicy.ON_APP_OPEN_HOURS -> context.getString(R.string.editor_update_on_open)
            else -> hours.toString()
        }
    }

    fun indexOf(hours: Int?): Int {
        val index = HOURS.indexOf(hours)
        return if (index >= 0) index else defaultIndex()
    }

    fun defaultIndex(): Int = HOURS.indexOf(DEFAULT_HOURS).coerceAtLeast(0)

    fun hoursAt(index: Int): Int? = HOURS.getOrNull(index)

    private const val DEFAULT_HOURS = 24
}
