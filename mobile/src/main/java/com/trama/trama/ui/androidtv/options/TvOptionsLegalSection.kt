package com.trama.trama.ui.androidtv.options

import android.content.Intent
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import com.trama.trama.BuildConfig
import com.trama.trama.R
import com.trama.trama.ui.common.LegalDocument
import com.trama.trama.ui.common.LegalDocumentDialog
import com.trama.trama.ui.common.PrivacyPolicyActivity

/**
 * Sección "Legal" de Opciones TV: condiciones de uso, política de privacidad, licencias de código
 * abierto y versión de la app. Mismo contenido que
 * [com.trama.trama.ui.fragments.settings.LegalSettingsFragment] (móvil). Es estática: no observa
 * nada, así que no necesita `detach()` ni re-render reactivo.
 */
class TvOptionsLegalSection(private val host: Fragment) {

    fun bind(rows: LinearLayout) {
        val ctx = host.requireContext()
        rows.removeAllViews()

        rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.legal_documents_header)))
        LegalDocument.entries.forEach { document ->
            val row = TvOptionsRows.actionRow(
                parent = rows,
                title = ctx.getString(document.titleRes),
                subtitle = if (document == LegalDocument.LICENSES) {
                    ctx.getString(R.string.legal_licenses_description)
                } else {
                    null
                },
                showChevron = true,
                onActivate = {
                    if (document == LegalDocument.PRIVACY) {
                        // Pantalla completa propia, no un diálogo sobre Opciones (ver
                        // PrivacyPolicyActivity).
                        host.startActivity(Intent(host.requireContext(), PrivacyPolicyActivity::class.java))
                    } else {
                        LegalDocumentDialog.show(host.requireContext(), document)
                    }
                }
            )
            row.tag = "legal:${document.name.lowercase()}"
            rows.addView(row)
        }

        rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.legal_app_header)))
        rows.addView(
            TvOptionsRows.plainText(
                rows,
                "${ctx.getString(R.string.app_name)} · " +
                    ctx.getString(R.string.legal_app_version, BuildConfig.VERSION_NAME)
            )
        )
    }
}
