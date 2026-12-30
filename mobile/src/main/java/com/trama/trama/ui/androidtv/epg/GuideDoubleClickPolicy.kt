package com.trama.trama.ui.androidtv.epg

import com.trama.trama.data.local.model.GuideDoubleClickAction

/** Decide qué hace el doble OK en la guía según el ajuste y el momento del programa. */
object GuideDoubleClickPolicy {

    enum class Timing { LIVE, FUTURE, PAST, GAP }

    enum class Outcome { NOTHING, SHOW_RECORDING_MENU, SHOW_CHANNEL_OPTIONS }

    /** Sin acción no hay que esperar un segundo OK: la pulsación simple actúa al instante. */
    fun waitsForSecondClick(action: GuideDoubleClickAction): Boolean =
        action != GuideDoubleClickAction.NONE

    fun decide(action: GuideDoubleClickAction, timing: Timing): Outcome = when (action) {
        GuideDoubleClickAction.NONE -> Outcome.NOTHING
        GuideDoubleClickAction.CHANNEL_OPTIONS -> Outcome.SHOW_CHANNEL_OPTIONS
        GuideDoubleClickAction.RECORDING -> when (timing) {
            Timing.LIVE, Timing.FUTURE -> Outcome.SHOW_RECORDING_MENU
            Timing.PAST, Timing.GAP -> Outcome.NOTHING
        }
    }
}
