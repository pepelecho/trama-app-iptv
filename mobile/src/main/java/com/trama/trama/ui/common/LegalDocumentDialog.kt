package com.trama.trama.ui.common

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.text.method.LinkMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale

/**
 * Documentos del apartado "Sobre Trama" de Opciones (móvil y TV). TERMS y LICENSES tienen su HTML
 * en `res/raw[-xx]/` y se muestran con [LegalDocumentDialog]. PRIVACY no lleva `contentRes`
 * (`null`): está publicada fuera de la app, en Google Sites — en móvil se abre en el navegador
 * ([PrivacyPolicyLinks]), en TV a pantalla completa ([PrivacyPolicyActivity]).
 */
enum class LegalDocument(@param:StringRes val titleRes: Int, @param:RawRes val contentRes: Int?) {
    TERMS(R.string.terms_dialog_title, R.raw.terms_and_conditions),
    PRIVACY(R.string.legal_privacy_title, null),
    LICENSES(R.string.legal_licenses_title, R.raw.open_source_licenses)
}

/**
 * Lector de un [LegalDocument] con HTML embebido (TERMS o LICENSES; PRIVACY no usa esto, ver
 * arriba): mismo diseño que la aceptación inicial de términos ([TermsAndConditionsDialogHelper])
 * pero de solo lectura — se cierra con BACK o con el botón.
 */
object LegalDocumentDialog {

    // Mismo motivo que en TermsAndConditionsDialogHelper: el tamaño final se fuerza después con
    // dialog.window.setLayout(...), así que inflar sin parent es seguro aquí.
    @SuppressLint("InflateParams")
    fun show(context: Context, document: LegalDocument): Dialog {
        val contentRes = requireNotNull(document.contentRes) {
            "${document.name} no tiene HTML embebido; PRIVACY se abre con PrivacyPolicyLinks/PrivacyPolicyActivity."
        }
        val dialog = Dialog(context, R.style.Theme_Trama_Dialog)
        val contentView = LayoutInflater.from(context)
            .inflate(R.layout.dialog_terms_and_conditions, null)
        dialog.setContentView(contentView)

        contentView.findViewById<TextView>(R.id.tvTermsTitle).setText(document.titleRes)

        val content: TextView = contentView.findViewById(R.id.tvTermsContent)
        val html = context.resources.openRawResource(contentRes)
            .bufferedReader()
            .use { it.readText() }
        content.text = TermsContentFormatter.format(context, html)
        content.movementMethod = LinkMovementMethod.getInstance()

        val closeButton: Button = contentView.findViewById(R.id.btnAcceptTerms)
        closeButton.setText(R.string.tv_dialog_close)
        // TV: borde blanco al tener el foco del mando (en móvil se queda la pastilla normal). Sin
        // tinte: el MaterialButton de Material3 teñía todo el fondo, borde incluido.
        if (AppLocale.isTelevision(context)) {
            closeButton.setBackgroundResource(R.drawable.bg_tv_dialog_btn_primary)
            closeButton.backgroundTintList = null
            // Con el foco del mando, el texto pasa a negrita (igual que Aceptar en Términos).
            val regular = ResourcesCompat.getFont(context, R.font.fira_sans_semibold)
            val bold = ResourcesCompat.getFont(context, R.font.fira_sans_bold)
            closeButton.typeface = regular
            closeButton.setOnFocusChangeListener { v, hasFocus ->
                (v as TextView).typeface = if (hasFocus) bold else regular
            }
        }
        closeButton.setOnClickListener { dialog.dismiss() }

        // D-pad (TV): el ScrollView solo desplaza con ARRIBA/ABAJO si el foco está en él o dentro
        // de él. Con el foco en el botón, el texto largo no se podía leer. Al llegar al final,
        // ABAJO pasa el foco al botón "Cerrar".
        val scrollView: View = contentView.findViewById(R.id.termsScrollView)
        scrollView.isFocusable = true

        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)

        val metrics = context.resources.displayMetrics
        dialog.show()
        dialog.window?.setLayout(
            (metrics.widthPixels * 0.92f).toInt(),
            (metrics.heightPixels * 0.82f).toInt()
        )
        // Tras show(): hasta entonces la ventana no tiene foco que repartir.
        scrollView.post { scrollView.requestFocus() }

        return dialog
    }
}
