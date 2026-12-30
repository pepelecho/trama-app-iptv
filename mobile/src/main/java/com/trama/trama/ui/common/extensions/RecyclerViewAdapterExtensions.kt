package com.trama.trama.ui.common.extensions

import androidx.recyclerview.widget.RecyclerView

/**
 * Ejecuta notificaciones de adapter de forma segura cuando el RecyclerView
 * puede estar en medio de un layout pass.
 */
inline fun RecyclerView.Adapter<*>.notifySafely(crossinline block: RecyclerView.Adapter<*>.() -> Unit) {
    try {
        block()
    } catch (_: IllegalStateException) {
    }
}
