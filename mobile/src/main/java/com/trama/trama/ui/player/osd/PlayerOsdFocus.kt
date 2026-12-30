package com.trama.trama.ui.player.osd

import androidx.recyclerview.widget.RecyclerView

private const val FOCUS_RETRY_ATTEMPTS = 8

/**
 * Pide foco para la fila [position] en cuanto exista su ViewHolder, reintentando varios frames.
 *
 * Necesario en TV: justo tras `submit()` / `scrollToPosition` el RecyclerView aún no ha hecho su
 * primer layout y `findViewHolderForAdapterPosition` no encuentra nada. Sin un foco inicial del
 * que partir, `dispatchKeyEvent` (que delega arriba/abajo en el focusSearch por defecto de
 * Android para estos menús) no tiene desde dónde moverse y el menú "no responde".
 *
 * Mismo comportamiento que la versión privada de [PlayerOverlay]; extraído aquí para poder
 * reutilizarlo desde [VodPlayerOverlay] sin tocar [PlayerOverlay].
 */
internal fun RecyclerView.requestChildFocusWhenReady(
    position: Int,
    attemptsLeft: Int = FOCUS_RETRY_ATTEMPTS,
    isStillRelevant: () -> Boolean
) {
    post {
        if (!isStillRelevant()) return@post
        val itemView = findViewHolderForAdapterPosition(position)?.itemView
        when {
            itemView != null -> itemView.requestFocus()
            attemptsLeft > 0 -> requestChildFocusWhenReady(position, attemptsLeft - 1, isStillRelevant)
        }
    }
}
