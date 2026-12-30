package com.trama.trama.ui.common

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.widget.TextView
import com.trama.trama.core.util.AppLocale

/**
 * Los botones de texto/píldora no dejan claro en TV que el mando está sobre ellos ("Usar esta
 * carpeta", "Cancelar" del PIN...). Solo en TV: con el foco, el botón pasa a fondo BLANCO con
 * letras NEGRAS, y al perderlo recupera exactamente su aspecto original. Se hace por tinte del
 * fondo, así vale para cualquier estilo (Material, píldora propia...). En móvil no cambia nada.
 */
object TvButtonFocus {

    fun apply(vararg buttons: TextView) {
        val first = buttons.firstOrNull() ?: return
        if (!AppLocale.isTelevision(first.context)) return
        buttons.forEach { button ->
            val originalTint = button.backgroundTintList
            val originalText = button.textColors
            button.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.backgroundTintList = ColorStateList.valueOf(Color.WHITE)
                    (v as? TextView)?.setTextColor(Color.BLACK)
                } else {
                    v.backgroundTintList = originalTint
                    (v as? TextView)?.setTextColor(originalText)
                }
            }
        }
    }
}
