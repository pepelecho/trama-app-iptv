package com.trama.trama.ui.player.sleep

import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import com.trama.trama.R
import com.trama.trama.ui.common.floating.FloatingCardHost

/**
 * Aviso de los últimos 60 s del temporizador de autoapagado ([AppSleepTimer]): tarjeta pequeña en
 * la esquina inferior derecha con la cuenta atrás, "+30 min" y "Cancelar temporizador". BACK solo
 * oculta el aviso (el temporizador sigue y Trama se cerrará igual). La cuenta se calcula siempre
 * a partir de [AppSleepTimer.remainingMs], así que no se reinicia si el aviso se muda de pantalla.
 */
internal class SleepTimerWarningCard : FloatingCardHost.Card(KEY) {

    override val layoutRes: Int = R.layout.view_sleep_timer_warning

    override val gravity: Int = Gravity.BOTTOM or Gravity.END

    /**
     * Con la barra de controles del reproductor abierta, la tarjeta se coloca justo encima de ella
     * (con [GAP_ABOVE_OBSTRUCTION_DP] de aire) en vez de taparla. El layout ya deja
     * [LAYOUT_BOTTOM_PADDING_DP] de zona segura bajo la tarjeta: se descuenta.
     */
    override fun bottomOffset(context: Context, obstructionPx: Int): Int {
        val density = context.resources.displayMetrics.density
        return obstructionPx + ((GAP_ABOVE_OBSTRUCTION_DP - LAYOUT_BOTTOM_PADDING_DP) * density).toInt()
    }

    override fun bind(view: View, close: () -> Unit): FloatingCardHost.Binding {
        val title = view.findViewById<TextView>(R.id.tvSleepWarningTitle)
        val extend = view.findViewById<TextView>(R.id.btnSleepWarningExtend)
        val cancel = view.findViewById<TextView>(R.id.btnSleepWarningCancel)
        val shownAtUptimeMs = SystemClock.uptimeMillis()
        var stopped = false

        val tick = object : Runnable {
            override fun run() {
                if (stopped) return
                val remaining = AppSleepTimer.remainingMs()
                if (remaining == null) {
                    close()
                    return
                }
                val seconds = ((remaining + 999L) / 1000L).toInt()
                title.text = view.context.getString(R.string.player_sleep_timer_warning_title, seconds)
                view.postDelayed(this, 1_000L)
            }
        }

        fun wire(button: TextView, onActivate: () -> Unit) {
            fun acceptsInput() = SystemClock.uptimeMillis() - shownAtUptimeMs >= INPUT_GUARD_MS
            button.setOnClickListener { if (acceptsInput()) onActivate() }
            button.setOnKeyListener { _, keyCode, event ->
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        // Al SOLTAR, y solo si la pulsación empezó con el aviso ya visible: un OK que
                        // el usuario tenía a medias para la pantalla de debajo no cuenta.
                        if (event.action == KeyEvent.ACTION_UP && event.downTime >= shownAtUptimeMs && acceptsInput()) {
                            onActivate()
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        wire(extend) { AppSleepTimer.extendFromWarning() }
        wire(cancel) { AppSleepTimer.cancelFromWarning() }
        // Extremos apuntan a sí mismos: el foco no se escapa a la pantalla de debajo.
        extend.nextFocusLeftId = extend.id
        extend.nextFocusRightId = cancel.id
        cancel.nextFocusLeftId = extend.id
        cancel.nextFocusRightId = cancel.id
        listOf(extend, cancel).forEach {
            it.nextFocusUpId = it.id
            it.nextFocusDownId = it.id
        }
        // Foco inicial en "+30 min": si alguien pulsa OK sin mirar, el temporizador sigue (más corto
        // de lo que pidió nunca: se respeta que quería que Trama se cerrara).
        if (view.isInTouchMode) {
            // Móvil: con focusableInTouchMode el primer toque solo daría el foco al botón.
            extend.isFocusableInTouchMode = false
            cancel.isFocusableInTouchMode = false
        } else {
            extend.post { extend.requestFocus() }
        }
        tick.run()

        return object : FloatingCardHost.Binding {
            override fun stop() {
                stopped = true
                view.removeCallbacks(tick)
            }

            override fun onBack() = close()
        }
    }

    companion object {
        const val KEY = "sleep_timer_warning"
        private const val INPUT_GUARD_MS = 400L
        private const val GAP_ABOVE_OBSTRUCTION_DP = 12

        /** paddingBottom de view_sleep_timer_warning.xml. */
        private const val LAYOUT_BOTTOM_PADDING_DP = 36
    }
}
