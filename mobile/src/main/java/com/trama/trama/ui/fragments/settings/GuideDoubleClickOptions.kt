package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.GuideDoubleClickAction

/** Opciones de "Al pulsar OK dos veces" (Guía TV): mismo orden y textos en fila y diálogo. */
object GuideDoubleClickOptions {

    private val ORDER = listOf(
        GuideDoubleClickAction.RECORDING,
        GuideDoubleClickAction.CHANNEL_OPTIONS,
        GuideDoubleClickAction.NONE
    )

    fun labels(context: Context): List<String> = ORDER.map { label(context, it) }

    fun label(context: Context, action: GuideDoubleClickAction): String = context.getString(
        when (action) {
            GuideDoubleClickAction.RECORDING -> R.string.guide_double_click_recording
            GuideDoubleClickAction.CHANNEL_OPTIONS -> R.string.guide_double_click_channel_options
            GuideDoubleClickAction.NONE -> R.string.guide_double_click_none
        }
    )

    fun indexOf(action: GuideDoubleClickAction): Int = ORDER.indexOf(action).coerceAtLeast(0)

    fun actionAt(index: Int): GuideDoubleClickAction =
        ORDER.getOrElse(index) { GuideDoubleClickAction.DEFAULT }
}
