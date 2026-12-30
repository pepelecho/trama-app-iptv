package com.trama.trama.ui.androidtv.sports

import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.trama.trama.R

/**
 * Menú flotante de una tarjeta de evento de Deportes en TV: se abre con OK SOLO cuando el evento
 * ofrece las dos acciones (ver + recordar); con una sola, OK la ejecuta directamente (ver
 * [com.trama.trama.ui.androidtv.viewholder.TvSportsEventCardViewHolder]). Mismo estilo que el menú
 * flotante de la Guía ([com.trama.trama.ui.androidtv.epg.EpgProgramActionsMenu]: popup anclado al
 * elemento, con icono por fila) y no el diálogo modal centrado de Opciones: el menú es contextual
 * a UNA tarjeta, así que se abre encima de ella.
 */
object TvSportsFloatingMenu {

    class Option(
        @DrawableRes val iconRes: Int,
        val label: CharSequence,
        val action: () -> Unit
    )

    fun show(anchor: View, options: List<Option>) {
        if (options.isEmpty()) return
        val context = anchor.context
        val density = context.resources.displayMetrics.density
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (6 * density).toInt()
            setPadding(padding, padding, padding, padding)
        }

        // Fondo y sombra en el propio PopupWindow, igual que el menú de la Guía.
        val popup = PopupWindow(
            content,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ContextCompat.getDrawable(context, R.drawable.epg_day_popup_background))
            elevation = 8f * density
        }

        val inflater = LayoutInflater.from(context)
        options.forEach { option ->
            val row = inflater.inflate(R.layout.item_tv_sports_row_menu_option, content, false) as TextView
            row.text = option.label
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(option.iconRes, 0, 0, 0)
            val activate = {
                popup.dismiss()
                option.action()
            }
            row.setOnClickListener { activate() }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { activate(); true }
                    // El menú es una columna: ←/→ no deben sacar el foco del popup.
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
            content.addView(row)
        }

        // Centrado sobre la tarjeta, sin salirse de la pantalla.
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val marginPx = (8 * density).toInt()
        val screen = context.resources.displayMetrics
        val x = (loc[0] + (anchor.width - content.measuredWidth) / 2)
            .coerceAtMost(screen.widthPixels - content.measuredWidth - marginPx)
            .coerceAtLeast(marginPx)
        val y = (loc[1] + (anchor.height - content.measuredHeight) / 2)
            .coerceAtMost(screen.heightPixels - content.measuredHeight - marginPx)
            .coerceAtLeast(marginPx)
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        content.post { content.getChildAt(0)?.requestFocus() }
    }
}
