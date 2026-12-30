package com.trama.trama.ui.fragments.settings

import com.trama.trama.BuildConfig
import com.trama.trama.R
import com.trama.trama.databinding.FragmentSettingsLegalBinding
import com.trama.trama.ui.common.LegalDocument
import com.trama.trama.ui.common.LegalDocumentDialog
import com.trama.trama.ui.common.PrivacyPolicyLinks
import com.trama.trama.ui.fragments.BaseFragment

/** Sección "Legal" de Ajustes: condiciones de uso, privacidad, licencias de código abierto y versión. */
class LegalSettingsFragment :
    BaseFragment<FragmentSettingsLegalBinding>(FragmentSettingsLegalBinding::inflate) {

    override fun initComponents() = Unit

    override fun initUi() {
        binding.tvLegalAppVersion.text = getString(
            R.string.legal_app_version,
            BuildConfig.VERSION_NAME
        ).let { "${getString(R.string.app_name)} · $it" }
    }

    override fun initListeners() {
        binding.rowLegalTerms.setOnClickListener { open(LegalDocument.TERMS) }
        binding.rowLegalPrivacy.setOnClickListener { open(LegalDocument.PRIVACY) }
        binding.rowLegalLicenses.setOnClickListener { open(LegalDocument.LICENSES) }
    }

    private fun open(document: LegalDocument) {
        if (document == LegalDocument.PRIVACY) {
            // Móvil: navegador del sistema. En TV es distinto (PrivacyPolicyActivity a pantalla
            // completa, ver TvOptionsLegalSection) porque muchas cajas de Android TV no tienen
            // navegador.
            PrivacyPolicyLinks.open(requireContext())
        } else {
            LegalDocumentDialog.show(requireContext(), document)
        }
    }
}
