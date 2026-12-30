package com.trama.trama.ui.common

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale
import com.trama.trama.ui.androidtv.options.TvOptionsConfirmDialog

object AppLocaleRestartDialog {

    private var activeDialog: AlertDialog? = null

    fun show(activity: Activity, languageCode: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (activeDialog?.isShowing == true) return

        if (AppLocale.isTelevision(activity)) {
            // TV: mismo diálogo que el resto de confirmaciones (mando, mismo estilo).
            activeDialog = TvOptionsConfirmDialog.show(
                context = activity,
                title = activity.getString(R.string.settings_language_restart_title),
                message = activity.getString(R.string.settings_language_restart_message),
                negativeLabel = activity.getString(R.string.settings_language_restart_later),
                positiveLabel = activity.getString(R.string.settings_language_restart_now)
            ) { AppLocale.restartApp(activity, languageCode) }.also { dialog ->
                dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
            }
            return
        }

        activeDialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.settings_language_restart_title)
            .setMessage(R.string.settings_language_restart_message)
            .setPositiveButton(R.string.settings_language_restart_now) { _, _ ->
                AppLocale.restartApp(activity, languageCode)
            }
            .setNegativeButton(R.string.settings_language_restart_later) { dialog, _ ->
                dialog.dismiss()
            }
            .setCancelable(false)
            .create()
            .also { dialog ->
                dialog.setOnDismissListener {
                    if (activeDialog === dialog) {
                        activeDialog = null
                    }
                }
                dialog.show()
            }
    }

    fun dismiss() {
        activeDialog?.dismiss()
        activeDialog = null
    }
}
