package com.trama.trama.ui.common

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R

/**
 * Diálogo estándar del móvil (mensaje, confirmación o lista corta de opciones) con el mismo aspecto
 * que el gestor de archivos: superficie oscura redondeada, título, texto, botón verde y «Cancelar».
 */
object TramaDialog {

    /** Mensaje o confirmación. Sin [negativeText] solo hay botón de aceptar. */
    fun show(
        context: Context,
        title: CharSequence,
        message: CharSequence? = null,
        positiveText: CharSequence,
        negativeText: CharSequence? = null,
        cancelable: Boolean = true,
        onPositive: (() -> Unit)? = null
    ): AlertDialog = build(context, title, message, cancelable) { dialog, view ->
        val primary = view.findViewById<TextView>(R.id.btnDlgPrimary)
        primary.text = positiveText
        primary.setOnClickListener { dialog.dismiss(); onPositive?.invoke() }
        val secondary = view.findViewById<TextView>(R.id.btnDlgSecondary)
        if (negativeText == null) secondary.visibility = View.GONE else {
            secondary.text = negativeText
            secondary.setOnClickListener { dialog.dismiss() }
        }
    }

    /** Lista corta de opciones (una fila por opción) y «Cancelar». */
    fun showChoice(
        context: Context,
        title: CharSequence,
        options: List<CharSequence>,
        cancelText: CharSequence = context.getString(android.R.string.cancel),
        onSelected: (Int) -> Unit
    ): AlertDialog = build(context, title, null, true) { dialog, view ->
        view.findViewById<View>(R.id.btnDlgPrimary).visibility = View.GONE
        view.findViewById<View>(R.id.dlgDivider).visibility = View.GONE
        val box = view.findViewById<LinearLayout>(R.id.dlgOptions)
        box.visibility = View.VISIBLE
        val density = context.resources.displayMetrics.density
        options.forEachIndexed { index, text ->
            box.addView(TextView(context).apply {
                this.text = text
                textSize = 16f
                typeface = ResourcesCompat.getFont(context, R.font.fira_sans_medium)
                setTextColor(context.getColor(R.color.text_light))
                gravity = Gravity.CENTER_VERTICAL
                minHeight = (56 * density).toInt()
                setPadding((16 * density).toInt(), 0, (16 * density).toInt(), 0)
                setBackgroundResource(R.drawable.fm_row)
                isFocusable = true
                setOnClickListener { dialog.dismiss(); onSelected(index) }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * density).toInt() }
            })
        }
        val secondary = view.findViewById<TextView>(R.id.btnDlgSecondary)
        secondary.text = cancelText
        secondary.setOnClickListener { dialog.dismiss() }
    }

    /** Diálogo de espera sin botones (no cancelable); el llamador lo cierra con `dismiss()`. */
    fun showBusy(context: Context, message: CharSequence): AlertDialog =
        build(context, message, null, false) { _, view ->
            // Texto de espera compacto (el título de 22 sp resultaba enorme para un aviso breve).
            view.findViewById<TextView>(R.id.tvDlgTitle).apply {
                textSize = 16f
                typeface = ResourcesCompat.getFont(context, R.font.fira_sans_medium)
            }
            view.findViewById<View>(R.id.btnDlgPrimary).visibility = View.GONE
            view.findViewById<View>(R.id.btnDlgSecondary).visibility = View.GONE
            view.findViewById<View>(R.id.dlgDivider).visibility = View.GONE
        }

    private fun build(
        context: Context,
        title: CharSequence,
        message: CharSequence?,
        cancelable: Boolean,
        bind: (AlertDialog, View) -> Unit
    ): AlertDialog {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_trama_message, null)
        view.findViewById<TextView>(R.id.tvDlgTitle).text = title
        view.findViewById<TextView>(R.id.tvDlgMessage).apply {
            if (message != null) { text = message; visibility = View.VISIBLE }
        }
        val dialog = MaterialAlertDialogBuilder(context).setView(view).setCancelable(cancelable).create()
        bind(dialog, view)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        val metrics = context.resources.displayMetrics
        val width = minOf(metrics.widthPixels * 9 / 10, (560 * metrics.density).toInt())
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        return dialog
    }
}
