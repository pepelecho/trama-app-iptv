package com.trama.trama.ui.playlist.wizard

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import com.trama.trama.ui.common.TramaAppCompatActivity
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.SerializationCompat.getSerializableExtraCompat
import com.trama.trama.core.util.TermsAcceptanceStore
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.ui.common.TermsAndConditionsDialogHelper

class PlaylistWizardActivity : TramaAppCompatActivity(), FirstLaunchPresentationHost {

    private var termsDialog: Dialog? = null
    private var termsAcceptancePending = false
    private lateinit var termsTouchBlocker: View
    private lateinit var fragmentContainer: ViewGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlist_wizard_shell)

        termsTouchBlocker = findViewById(R.id.termsTouchBlocker)
        fragmentContainer = findViewById(R.id.fragment_container)
        setupTermsGate()
        setupBackPressBlocker()

        if (savedInstanceState != null) {
            if (termsAcceptancePending) {
                window.decorView.postDelayed({ showTermsDialog() }, 200L)
            }
            return
        }

        val playlistId = intent.getLongExtra(EXTRA_PLAYLIST_ID, 0L).takeIf { it != 0L }
        val presetType = intent.getSerializableExtraCompat(EXTRA_PLAYLIST_TYPE, PlaylistType::class.java)

        supportFragmentManager.beginTransaction()
            .replace(
                R.id.fragment_container,
                PlaylistWizardFragment.newInstance(
                    firstLaunch = isFirstLaunchFlow(),
                    embedded = false,
                    playlistId = playlistId,
                    playlistType = presetType
                )
            )
            .commit()
    }

    override fun onFirstLaunchEntryAnimationFinished() {
        if (!termsAcceptancePending) return
        window.decorView.postDelayed({
            if (!termsAcceptancePending || isFinishing) return@postDelayed
            showTermsDialog()
        }, TERMS_DIALOG_DELAY_MS)
    }

    override fun onDestroy() {
        termsDialog?.dismiss()
        termsDialog = null
        super.onDestroy()
    }

    fun isTermsAcceptancePending(): Boolean = termsAcceptancePending

    private fun isFirstLaunchFlow(): Boolean =
        intent.getBooleanExtra(EXTRA_FIRST_LAUNCH, false)

    private fun setupTermsGate() {
        if (!isFirstLaunchFlow() || TermsAcceptanceStore.hasAccepted(this)) return
        termsAcceptancePending = true
        termsTouchBlocker.visibility = View.VISIBLE
        // La capa solo intercepta TOQUES: con el mando (TV) el foco llegaba igualmente a los
        // campos de texto de debajo y se podía escribir antes de aceptar. Mientras tanto, nada
        // del asistente puede recibir el foco; lo retiene la propia capa.
        fragmentContainer.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        termsTouchBlocker.post { if (termsAcceptancePending) termsTouchBlocker.requestFocus() }
    }

    private fun releaseTermsGate() {
        termsAcceptancePending = false
        fragmentContainer.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        termsTouchBlocker.visibility = View.GONE
        // TV: el foco estaba en la capa (ya oculta); se lleva al primer elemento del asistente
        // para que el mando no se quede sin nada enfocado.
        if (AppLocale.isTelevision(this)) fragmentContainer.post { fragmentContainer.requestFocus() }
    }

    private fun setupBackPressBlocker() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (termsAcceptancePending) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
    }

    private fun showTermsDialog() {
        if (termsDialog?.isShowing == true || isFinishing) return

        termsDialog = TermsAndConditionsDialogHelper.show(this) {
            TermsAcceptanceStore.markAccepted(this)
            releaseTermsGate()
        }.apply {
            setOnDismissListener { termsDialog = null }
        }
    }

    companion object {
        private const val EXTRA_PLAYLIST_ID = "playlist_id"
        private const val EXTRA_PLAYLIST_TYPE = "playlist_type"
        private const val EXTRA_FIRST_LAUNCH = "first_launch"
        private const val TERMS_DIALOG_DELAY_MS = 400L

        fun newIntent(
            context: Context,
            playlistId: Long? = null,
            type: PlaylistType? = null,
            firstLaunch: Boolean = false
        ): Intent {
            return Intent(context, PlaylistWizardActivity::class.java).apply {
                playlistId?.let { putExtra(EXTRA_PLAYLIST_ID, it) }
                type?.let { putExtra(EXTRA_PLAYLIST_TYPE, it) }
                putExtra(EXTRA_FIRST_LAUNCH, firstLaunch)
            }
        }
    }
}
