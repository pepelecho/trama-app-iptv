package com.trama.trama.ui.common

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.text.method.LinkMovementMethod
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale

object TermsAndConditionsDialogHelper {

    // Un Dialog no tiene un parent real antes de setContentView(); el tamaño final se fuerza
    // explícitamente después con dialog.window.setLayout(...), así que el root inflado sin
    // parent es seguro aquí — es el patrón estándar de Android para diálogos personalizados.
    @SuppressLint("InflateParams")
    fun show(context: Context, onAccepted: () -> Unit): Dialog {
        val dialog = Dialog(context, R.style.Theme_Trama_Dialog)
        val contentView = LayoutInflater.from(context)
            .inflate(R.layout.dialog_terms_and_conditions, null)
        dialog.setContentView(contentView)

        val tvTermsContent: TextView = contentView.findViewById(R.id.tvTermsContent)
        val btnAccept: Button = contentView.findViewById(R.id.btnAcceptTerms)

        val html = context.resources.openRawResource(R.raw.terms_and_conditions)
            .bufferedReader()
            .use { it.readText() }
        tvTermsContent.text = TermsContentFormatter.format(context, html)
        tvTermsContent.movementMethod = LinkMovementMethod.getInstance()

        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP
        }

        // TV: borde blanco al tener el foco del mando (en móvil se queda la pastilla normal). Con el
        // tema Material3 el <Button> es un MaterialButton, que tiñe TODO el fondo con colorPrimary
        // (borde incluido, que dejaba de verse): sin tinte, el drawable se pinta tal cual.
        if (AppLocale.isTelevision(context)) {
            btnAccept.setBackgroundResource(R.drawable.bg_tv_dialog_btn_primary)
            btnAccept.backgroundTintList = null
            // Con el foco del mando, el texto pasa a negrita (en reposo, semibold como el resto).
            val regular = ResourcesCompat.getFont(context, R.font.fira_sans_semibold)
            val bold = ResourcesCompat.getFont(context, R.font.fira_sans_bold)
            btnAccept.typeface = regular
            btnAccept.setOnFocusChangeListener { v, hasFocus ->
                (v as TextView).typeface = if (hasFocus) bold else regular
            }
        }

        btnAccept.setOnClickListener {
            onAccepted()
            dialog.dismiss()
        }

        val metrics = context.resources.displayMetrics
        val dialogWidth = (metrics.widthPixels * 0.92f).toInt()
        val dialogHeight = (metrics.heightPixels * 0.82f).toInt()

        dialog.show()

        dialog.window?.apply {
            setLayout(dialogWidth, dialogHeight)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }

        return dialog
    }
}
