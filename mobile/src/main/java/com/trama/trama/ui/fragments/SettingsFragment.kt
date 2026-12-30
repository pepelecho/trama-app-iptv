package com.trama.trama.ui.fragments

import com.trama.trama.ui.common.TopBarScrim
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.fragment.app.Fragment
import com.trama.trama.MainActivity
import com.trama.trama.R
import com.trama.trama.databinding.FragmentSettingsBinding
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.fragments.settings.GeneralSettingsFragment
import com.trama.trama.ui.fragments.settings.LegalSettingsFragment
import com.trama.trama.ui.fragments.settings.ListSettingsFragment
import com.trama.trama.ui.fragments.settings.OtherSettingsFragment
import com.trama.trama.ui.fragments.settings.ParentalSettingsFragment
import com.trama.trama.ui.fragments.settings.PlaybackSettingsFragment
import com.trama.trama.ui.fragments.settings.SportsSettingsFragment
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.fragments.settings.PlaylistEditorFragment
import com.trama.trama.ui.playlist.wizard.PlaylistWizardFragment
import java.util.ArrayDeque

class SettingsFragment :
    BaseFragment<FragmentSettingsBinding>(FragmentSettingsBinding::inflate),
    BackNavigationConsumer {

    private enum class OverlayMode { NONE, ADD_WIZARD, EDITOR }

    private val sectionLabels by lazy {
        listOf(
            getString(R.string.settings_section_general),
            getString(R.string.settings_section_lists),
            getString(R.string.settings_section_playback),
            getString(R.string.settings_section_sports),
            getString(R.string.settings_section_parental),
            getString(R.string.settings_section_other),
            getString(R.string.settings_section_legal)
        )
    }

    private val sectionHistory = ArrayDeque<Int>()
    private var currentSection = 0
    private var suppressSpinnerCallback = false
    private var overlayMode = OverlayMode.NONE

    private val settingsBackCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (handleBack()) return
            isEnabled = false
            requireActivity().onBackPressedDispatcher.onBackPressed()
            isEnabled = true
        }
    }

    override fun canHandleBack(): Boolean =
        overlayMode != OverlayMode.NONE ||
            childFragmentManager.backStackEntryCount > 0 ||
            sectionHistory.isNotEmpty() ||
            currentSection != SECTION_GENERAL

    override fun handleBack(): Boolean {
        when {
            overlayMode != OverlayMode.NONE -> {
                closeOverlay()
                return true
            }
            childFragmentManager.backStackEntryCount > 0 -> {
                childFragmentManager.popBackStack()
                return true
            }
            sectionHistory.isNotEmpty() -> {
                navigateToSection(sectionHistory.removeLast())
                return true
            }
            currentSection != SECTION_GENERAL -> {
                navigateToSection(SECTION_GENERAL)
                return true
            }
        }
        return false
    }

    override fun initComponents() {
        TopBarScrim.bind(this, binding.settingsScrollView)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, settingsBackCallback)

        childFragmentManager.addOnBackStackChangedListener {
            if (overlayMode != OverlayMode.NONE &&
                childFragmentManager.backStackEntryCount == 0
            ) {
                hideOverlayUi()
            }
        }
    }

    override fun initUi() {
        SpinnerHelper.setItems(
            requireContext(),
            binding.spSettingsSection,
            sectionLabels
        )

        binding.spSettingsSection.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    if (suppressSpinnerCallback || position == currentSection) return
                    sectionHistory.addLast(currentSection)
                    navigateToSection(position)
                }

                override fun onNothingSelected(
                    parent: android.widget.AdapterView<*>?
                ) = Unit
            }

        binding.icLeft.setOnClickListener { closeOverlay() }
        navigateToSection(0)
    }

    fun openAddPlaylistWizard() {
        showOverlay(
            mode = OverlayMode.ADD_WIZARD,
            titleRes = R.string.wizard_add_title,
            fragment = PlaylistWizardFragment.newInstance(embedded = true)
        )
    }

    fun openPlaylistEditor(playlistId: Long) {
        showOverlay(
            mode = OverlayMode.EDITOR,
            titleRes = R.string.wizard_edit_title,
            fragment = PlaylistEditorFragment.newInstance(playlistId)
        )
    }

    private fun showOverlay(mode: OverlayMode, @StringRes titleRes: Int, fragment: Fragment) {
        overlayMode = mode
        configureOverlayChrome(mode, titleRes)

        binding.settingsScrollView.visibility = View.GONE
        binding.settingsOverlay.visibility = View.VISIBLE
        setMainMenuVisible()
        if (mode == OverlayMode.ADD_WIZARD) (activity as? MainActivity)?.setSyncBannerSuppressed(true)

        val transaction = childFragmentManager.beginTransaction()
            .replace(binding.overlayContainer.id, fragment)
            .addToBackStack(OVERLAY_BACK_STACK)
        // Mismo riesgo que en loadFragment() -- ver el comentario de ahí.
        if (childFragmentManager.isStateSaved) {
            transaction.commitAllowingStateLoss()
        } else {
            transaction.commit()
        }
    }

    private fun configureOverlayChrome(mode: OverlayMode, @StringRes titleRes: Int) {
        val overlayParams = binding.overlayContainer.layoutParams as ConstraintLayout.LayoutParams

        when (mode) {
            OverlayMode.ADD_WIZARD -> {
                binding.titleContainer.visibility = View.GONE
                overlayParams.topToBottom = ConstraintLayout.LayoutParams.UNSET
                overlayParams.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                overlayParams.topMargin = resources.getDimensionPixelSize(
                    R.dimen.settings_title_margin_with_menu
                )
            }
            OverlayMode.EDITOR -> {
                binding.titleContainer.visibility = View.VISIBLE
                binding.categoryName.setText(titleRes)
                applyTitleMargin()
                overlayParams.topToTop = ConstraintLayout.LayoutParams.UNSET
                overlayParams.topToBottom = binding.titleContainer.id
                overlayParams.topMargin = 0
            }
            OverlayMode.NONE -> Unit
        }

        binding.overlayContainer.layoutParams = overlayParams
    }

    private fun applyTitleMargin() {
        (binding.titleContainer.layoutParams as ViewGroup.MarginLayoutParams).topMargin =
            resources.getDimensionPixelSize(R.dimen.settings_title_margin_with_menu)
    }

    private fun closeOverlay() {
        if (overlayMode == OverlayMode.NONE) return

        if (childFragmentManager.backStackEntryCount > 1) {
            childFragmentManager.popBackStack()
            return
        }

        if (overlayMode == OverlayMode.EDITOR) {
            val editor = childFragmentManager.findFragmentById(binding.overlayContainer.id)
            if (editor is PlaylistEditorFragment) {
                if (!editor.tryNavigateBack()) return
                return
            }
        }

        if (childFragmentManager.backStackEntryCount > 0) {
            childFragmentManager.popBackStack()
        } else {
            hideOverlayUi()
        }
    }

    private fun hideOverlayUi() {
        val wasAddWizard = overlayMode == OverlayMode.ADD_WIZARD
        overlayMode = OverlayMode.NONE
        binding.titleContainer.visibility = View.VISIBLE
        binding.settingsScrollView.visibility = View.VISIBLE
        binding.settingsOverlay.visibility = View.GONE
        setMainMenuVisible()
        if (wasAddWizard) (activity as? MainActivity)?.setSyncBannerSuppressed(false)
    }

    private fun setMainMenuVisible() {
        (activity as? MainActivity)?.setMenuVisible(true)
    }

    private fun navigateToSection(position: Int) {
        currentSection = position
        suppressSpinnerCallback = true
        binding.spSettingsSection.setSelection(position)
        suppressSpinnerCallback = false
        loadFragment(createSectionFragment(position))
    }

    private fun createSectionFragment(position: Int): Fragment = when (position) {
        SECTION_GENERAL -> GeneralSettingsFragment()
        SECTION_LISTS -> ListSettingsFragment()
        SECTION_PLAYBACK -> PlaybackSettingsFragment()
        SECTION_SPORTS -> SportsSettingsFragment()
        SECTION_PARENTAL -> ParentalSettingsFragment()
        SECTION_OTHER -> OtherSettingsFragment()
        SECTION_LEGAL -> LegalSettingsFragment()
        else -> GeneralSettingsFragment()
    }

    private fun loadFragment(fragment: Fragment) {
        if (childFragmentManager.backStackEntryCount > 0) {
            childFragmentManager.popBackStack(
                null,
                androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
        }

        val transaction = childFragmentManager.beginTransaction()
            .replace(binding.settingsContainer.id, fragment)
        // El Spinner de secciones puede volver a disparar onItemSelected desde un onMeasure()
        // (AbsSpinner.handleDataChanged(), sin que el usuario toque nada) en un momento en que la
        // Activity ya pasó por onSaveInstanceState (p. ej. la app va a segundo plano justo
        // entonces) -- commit() normal lanzaba `IllegalStateException: Can not perform this
        // action after onSaveInstanceState`. Mismo patrón que TvMainActivity.openDestination.
        if (childFragmentManager.isStateSaved) {
            transaction.commitAllowingStateLoss()
        } else {
            transaction.commit()
        }

        resetScrollPosition()
    }

    private fun resetScrollPosition() {
        binding.settingsScrollView.post {
            binding.settingsScrollView.scrollTo(0, 0)
        }
    }

    companion object {
        private const val OVERLAY_BACK_STACK = "settings_overlay"
        private const val SECTION_GENERAL = 0
        private const val SECTION_LISTS = 1
        private const val SECTION_PLAYBACK = 2
        private const val SECTION_SPORTS = 3
        private const val SECTION_PARENTAL = 4
        private const val SECTION_OTHER = 5
        private const val SECTION_LEGAL = 6
    }
}
