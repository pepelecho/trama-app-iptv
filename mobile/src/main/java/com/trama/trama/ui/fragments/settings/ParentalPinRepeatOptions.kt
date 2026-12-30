package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.ParentalPinRepeatMode

/**
 * Opciones de "Volver a pedir el PIN cuando" (Control parental), compartidas por móvil (Spinner)
 * y TV (fila + diálogo de elección): mismo orden y mismos textos en ambas plataformas.
 */
object ParentalPinRepeatOptions {

    private val ORDER = listOf(
        ParentalPinRepeatMode.ON_UNPROTECTED_CHANNEL,
        ParentalPinRepeatMode.NEVER_IN_SESSION,
        ParentalPinRepeatMode.ALWAYS
    )

    fun labels(context: Context): List<String> = ORDER.map { label(context, it) }

    fun label(context: Context, mode: ParentalPinRepeatMode): String = context.getString(
        when (mode) {
            ParentalPinRepeatMode.ON_UNPROTECTED_CHANNEL -> R.string.parental_settings_pin_repeat_on_unprotected
            ParentalPinRepeatMode.NEVER_IN_SESSION -> R.string.parental_settings_pin_repeat_never_in_session
            ParentalPinRepeatMode.ALWAYS -> R.string.parental_settings_pin_repeat_always
        }
    )

    fun indexOf(mode: ParentalPinRepeatMode): Int = ORDER.indexOf(mode).coerceAtLeast(0)

    fun modeAt(index: Int): ParentalPinRepeatMode = ORDER.getOrElse(index) { ParentalPinRepeatMode.DEFAULT }
}
