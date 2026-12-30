package com.trama.trama.ui.androidtv.options

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import androidx.appcompat.widget.AppCompatEditText

/**
 * EditText de los campos de Opciones TV. Cuando el teclado está abierto, **una sola pulsación de
 * Atrás** cierra el teclado Y sale del modo edición (el EditText normal necesita dos: una para el
 * IME y otra para el foco). Así ↑/↓ vuelven a navegar inmediatamente.
 */
class TvFieldEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {

    /** Devuelve `true` si consume la pulsación (ya ha salido del modo edición). */
    var onImeBack: (() -> Boolean)? = null

    private var consumedBack = false

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            when {
                event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 -> {
                    consumedBack = onImeBack?.invoke() == true
                    if (consumedBack) return true
                }
                event.action == KeyEvent.ACTION_UP && consumedBack -> {
                    consumedBack = false
                    return true
                }
            }
        }
        return super.onKeyPreIme(keyCode, event)
    }
}
