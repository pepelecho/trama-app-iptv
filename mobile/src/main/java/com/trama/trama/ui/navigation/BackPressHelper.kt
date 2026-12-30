package com.trama.trama.ui.navigation

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.trama.trama.R

object BackPressHelper {

    private const val EXIT_CONFIRM_MS = 2_000L

    fun setupExitBehavior(
        activity: ComponentActivity,
        isMenuOpen: () -> Boolean,
        closeMenu: () -> Unit,
        canGoBackContent: () -> Boolean,
        goBackContent: () -> Unit,
        isAtRoot: () -> Boolean,
        confirmExitOnBack: () -> Boolean = { true },
        /** Por defecto cierra la app; TV puede usar moveTaskToBack. */
        onExit: () -> Unit = { activity.finishAffinity() }
    ) {
        activity.onBackPressedDispatcher.addCallback(
            activity,
            ExitBackPressedCallback(
                activity,
                isMenuOpen,
                closeMenu,
                canGoBackContent,
                goBackContent,
                isAtRoot,
                confirmExitOnBack,
                onExit
            )
        )
    }

    private class ExitBackPressedCallback(
        private val activity: ComponentActivity,
        private val isMenuOpen: () -> Boolean,
        private val closeMenu: () -> Unit,
        private val canGoBackContent: () -> Boolean,
        private val goBackContent: () -> Unit,
        private val isAtRoot: () -> Boolean,
        private val confirmExitOnBack: () -> Boolean,
        private val onExit: () -> Unit
    ) : OnBackPressedCallback(true) {

        private val decorView = activity.window.decorView

        override fun handleOnBackPressed() {
            when {
                isMenuOpen() -> closeMenu()
                canGoBackContent() -> {
                    clearExitConfirm()
                    goBackContent()
                }
                isAtRoot() && !confirmExitOnBack() -> confirmExit()
                isAtRoot() && isExitConfirmPending() -> confirmExit()
                isAtRoot() -> promptExitConfirm()
            }
        }

        private fun isExitConfirmPending(): Boolean {
            val lastPress = decorView.getTag(R.id.back_press_exit_time) as? Long ?: return false
            return System.currentTimeMillis() - lastPress < EXIT_CONFIRM_MS
        }

        private fun clearExitConfirm() {
            decorView.setTag(R.id.back_press_exit_time, null)
        }

        private fun confirmExit() {
            clearExitConfirm()
            onExit()
        }

        private fun promptExitConfirm() {
            decorView.setTag(R.id.back_press_exit_time, System.currentTimeMillis())
            Toast.makeText(
                activity,
                activity.getString(R.string.back_press_exit_confirm),
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
