package com.trama.trama.ui.androidtv.options

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R

/** Confirmación TV: Cancelar / Confirmar navegables con mando. */
object TvOptionsConfirmDialog {

    fun show(
        context: Context,
        title: CharSequence,
        message: CharSequence,
        negativeLabel: CharSequence,
        positiveLabel: CharSequence,
        /** Solo al pulsar el botón negativo; cerrar con BACK no lo dispara. */
        onNegative: (() -> Unit)? = null,
        onPositive: () -> Unit
    ): AlertDialog {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_tv_options_confirm, null)
        content.findViewById<TextView>(R.id.tvTvConfirmTitle).text = title
        content.findViewById<TextView>(R.id.tvTvConfirmMessage).text = message
        val negative = content.findViewById<TextView>(R.id.btnTvConfirmNegative)
        val positive = content.findViewById<TextView>(R.id.btnTvConfirmPositive)
        negative.text = negativeLabel
        positive.text = positiveLabel
        positive.setTextColor(context.getColor(R.color.white))

        lateinit var dialog: AlertDialog
        negative.setOnClickListener {
            dialog.dismiss()
            onNegative?.invoke()
        }
        positive.setOnClickListener {
            dialog.dismiss()
            onPositive()
        }
        listOf(negative, positive).forEach { button ->
            button.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        button.performClick()
                        true
                    }
                    else -> false
                }
            }
        }
        negative.nextFocusRightId = positive.id
        positive.nextFocusLeftId = negative.id

        dialog = MaterialAlertDialogBuilder(context)
            .setView(content)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        // Capa oscura detrás: sin ella el texto de la pantalla de atrás asoma por encima del diálogo.
        dialog.window?.setDimAmount(0.65f)
        dialog.setOnShowListener {
            negative.post { negative.requestFocus() }
        }
        dialog.show()
        return dialog
    }
}
