package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.repository.PlaylistUpdatePolicy

/**
 * Opciones del desplegable "Actualizar cada" de una fuente EPG.
 * [PlaylistUpdatePolicy.ON_APP_OPEN_HOURS] es "Actualizar al abrir la app"; va justo debajo de
 * "Manual" y NO es la predeterminada ([EpgSourceEntity.DEFAULT_UPDATE_INTERVAL_HOURS]).
 */
object EpgUpdateIntervalOptions {

    val HOURS: List<Int?> = listOf(
        null, PlaylistUpdatePolicy.ON_APP_OPEN_HOURS, 2, 4, 8, 16, 24, 48, 72, 96, 120, 144, 168
    )

    fun labels(context: Context): List<String> = HOURS.map { hours ->
        when (hours) {
            null -> context.getString(R.string.editor_epg_update_interval_manual)
            PlaylistUpdatePolicy.ON_APP_OPEN_HOURS -> context.getString(R.string.editor_update_on_open)
            else -> context.resources.getQuantityString(
                R.plurals.editor_epg_update_interval_hours,
                hours,
                hours
            )
        }
    }

    fun indexOf(hours: Int?): Int {
        val index = HOURS.indexOf(hours)
        return if (index >= 0) index else defaultIndex()
    }

    fun defaultIndex(): Int = HOURS.indexOf(EpgSourceEntity.DEFAULT_UPDATE_INTERVAL_HOURS).coerceAtLeast(0)

    fun hoursAt(index: Int): Int? = HOURS.getOrNull(index)
}
