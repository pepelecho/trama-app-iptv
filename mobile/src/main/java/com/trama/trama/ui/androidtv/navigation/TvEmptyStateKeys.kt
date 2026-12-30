package com.trama.trama.ui.androidtv.navigation

import android.view.KeyEvent
import android.view.View

/**
 * Teclas del texto de estado vacío enfocable de una sección TV (Cine, Series, Deportes, TV), igual
 * que el de Grabaciones: es lo único enfocable de la pantalla, así que IZQUIERDA lleva al menú
 * ([onLeft]) y ARRIBA/ABAJO/DERECHA no mueven el foco a ningún otro sitio.
 */
fun emptyStateKeyListener(onLeft: () -> Unit): View.OnKeyListener =
    View.OnKeyListener { _, keyCode, event ->
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (event.action == KeyEvent.ACTION_DOWN) onLeft()
                true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> true
            else -> false
        }
    }
