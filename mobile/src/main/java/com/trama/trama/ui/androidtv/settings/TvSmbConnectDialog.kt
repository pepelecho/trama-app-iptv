package com.trama.trama.ui.androidtv.settings

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.ui.androidtv.options.TvOptionsRows

/**
 * Datos de conexión a un servidor SMB (servidor, recurso compartido, usuario y contraseña) para
 * Android TV, con los mismos campos que Opciones > Otros. Sirve cuando aún no hay ninguno guardado
 * (p. ej. al importar un backup en el primer arranque). No guarda nada: devuelve los datos tal cual.
 */
object TvSmbConnectDialog {

    data class Input(val host: String, val share: String, val username: String, val password: String)

    fun show(
        context: Context,
        title: CharSequence,
        message: CharSequence,
        onConnect: (Input) -> Unit
    ): AlertDialog {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_tv_smb_connect, null)
        content.findViewById<TextView>(R.id.tvTvSmbTitle).text = title
        content.findViewById<TextView>(R.id.tvTvSmbMessage).text = message
        val fields = content.findViewById<LinearLayout>(R.id.tvTvSmbFields)
        val cancel = content.findViewById<TextView>(R.id.btnTvSmbCancel)
        val connect = content.findViewById<TextView>(R.id.btnTvSmbConnect)
        cancel.text = context.getString(android.R.string.cancel)
        connect.text = context.getString(R.string.tv_smb_connect_button)

        fun addField(label: Int, hint: Int? = null, inputType: Int = InputType.TYPE_CLASS_TEXT): EditText {
            val row = TvOptionsRows.fieldRow(
                parent = fields,
                label = context.getString(label),
                hint = hint?.let(context::getString),
                inputType = inputType
            )
            fields.addView(row)
            return row.findViewById(R.id.etOptionsFieldValue)
        }

        val host = addField(R.string.other_settings_recording_smb_host, R.string.tv_smb_connect_host_hint)
        val share = addField(R.string.other_settings_recording_smb_share, R.string.tv_smb_connect_share_hint)
        val user = addField(R.string.other_settings_recording_smb_username)
        val password = addField(
            R.string.other_settings_recording_smb_password,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

        lateinit var dialog: AlertDialog
        cancel.setOnClickListener { dialog.dismiss() }
        connect.setOnClickListener {
            val input = Input(
                host = host.text.toString().trim(),
                share = share.text.toString().trim(),
                username = user.text.toString().trim(),
                password = password.text.toString()
            )
            // Servidor y recurso son imprescindibles; sin ellos no se cierra y se marca el campo vacío.
            when {
                input.host.isEmpty() -> host.parentRowFocus()
                input.share.isEmpty() && !input.host.startsWith("\\\\") && !input.host.startsWith("//") ->
                    share.parentRowFocus()
                else -> {
                    dialog.dismiss()
                    onConnect(input)
                }
            }
        }
        listOf(cancel, connect).forEach { button ->
            button.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    button.performClick()
                    true
                } else {
                    false
                }
            }
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setView(content)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setOnShowListener {
            (host.parent as? ViewGroup)?.post { (host.parent as? ViewGroup)?.requestFocus() }
        }
        dialog.show()
        // Alto fijo (90 % de la pantalla): los campos van en un área con scroll y el título y los
        // botones quedan siempre a la vista. Sin esto el diálogo crecía más que la pantalla de TV y
        // los campos de abajo no se podían alcanzar.
        val metrics = context.resources.displayMetrics
        dialog.window?.setLayout(
            minOf(metrics.widthPixels * 9 / 10, (640 * metrics.density).toInt()),
            metrics.heightPixels * 9 / 10
        )
        return dialog
    }

    /** Lleva el foco a la fila (no al EditText, que en TV solo se edita tras pulsar OK en la fila). */
    private fun EditText.parentRowFocus() {
        (parent as? ViewGroup)?.requestFocus()
    }
}
