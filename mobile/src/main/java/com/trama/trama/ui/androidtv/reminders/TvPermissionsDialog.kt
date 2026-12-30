package com.trama.trama.ui.androidtv.reminders

import android.app.Activity
import android.content.Intent
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.reminders.OemSettingsNavigator
import com.trama.trama.reminders.ReminderReliabilityHelper
import com.trama.trama.tv.TvBackgroundLaunch

/**
 * Pantalla única de permisos de Trama en Android TV: "Alarmas y recordatorios"
 * (`SCHEDULE_EXACT_ALARM`) y "Mostrar sobre otras aplicaciones", cada uno con su estado real.
 *
 * Antes eran dos diálogos encadenados ([TvExactAlarmPrompt] y [TvReminderOverlayPrompt]) y el
 * segundo solo se proponía si el primero no hacía falta: al ir a Ajustes con el primero, el segundo
 * no aparecía hasta el siguiente arranque. Aquí los dos están en la misma pantalla, que sigue
 * abierta mientras el usuario va a Ajustes y, al volver ([refresh], desde `onResume`), vuelve a
 * leer el estado REAL de cada permiso: nunca da uno por concedido solo por haber vuelto. Con los
 * dos concedidos se cierra sola.
 *
 * Cuándo se propone cada permiso no cambia: alarmas exactas mientras falte y no se haya silenciado
 * ([ReminderReliabilityHelper.shouldPrompt]); "sobre otras aplicaciones" solo si [includeOverlay]
 * (ya hay recordatorios, o se acaba de activar uno) y no se ha silenciado. "Ahora no" silencia los
 * que sigan pendientes, igual que los diálogos anteriores; cerrar con BACK no silencia nada.
 */
class TvPermissionsDialog private constructor(private val activity: Activity) {

    private lateinit var dialog: AlertDialog
    private lateinit var remindersButton: TextView
    private lateinit var overlayButton: TextView
    private lateinit var laterButton: TextView

    val isShowing: Boolean get() = ::dialog.isInitialized && dialog.isShowing

    private fun show() {
        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_tv_permissions, null)
        remindersButton = content.findViewById(R.id.btnTvPermissionReminders)
        overlayButton = content.findViewById(R.id.btnTvPermissionOverlay)
        laterButton = content.findViewById(R.id.btnTvPermissionsLater)

        remindersButton.setOnClickListener { openExactAlarmSettings() }
        overlayButton.setOnClickListener { openOverlaySettings() }
        laterButton.setOnClickListener {
            dialog.dismiss()
            silencePending()
        }
        listOf(remindersButton, overlayButton, laterButton).forEach(::wireDpadCenter)

        dialog = MaterialAlertDialogBuilder(activity)
            .setView(content)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setOnShowListener { laterButton.post { focusFirstPending() } }
        bindState()
        dialog.show()
    }

    /** Al volver de Ajustes: vuelve a leer el estado real de los dos permisos. */
    fun refresh() {
        if (!isShowing) return
        if (!hasPendingPermission(activity)) {
            dialog.dismiss()
            return
        }
        val focusWasLost = currentFocus()?.let { it.isFocusable && it.isShown } != true
        bindState()
        if (focusWasLost) focusFirstPending()
    }

    fun dismiss() {
        if (isShowing) dialog.dismiss()
    }

    private fun bindState() {
        bindButton(
            remindersButton,
            granted = !needsExactAlarms(activity),
            available = OemSettingsNavigator.resolveExactAlarmIntent(activity) != null
        )
        bindButton(
            overlayButton,
            granted = TvBackgroundLaunch.canLaunchFromBackground(activity),
            available = TvBackgroundLaunch.overlaySettingsIntent(activity) != null
        )
    }

    /** Pendiente → botón "Activar" focusable; concedido → "Activado", solo informativo (sin foco). */
    private fun bindButton(button: TextView, granted: Boolean, available: Boolean) {
        val actionable = !granted && available
        button.text = activity.getString(
            when {
                granted -> R.string.tv_permissions_granted
                available -> R.string.tv_permissions_activate
                else -> R.string.tv_permissions_unavailable
            }
        )
        if (actionable) {
            button.setBackgroundResource(R.drawable.bg_tv_dialog_btn_primary)
            button.setTextColor(activity.getColor(R.color.white))
        } else {
            button.background = null
            button.setTextColor(activity.getColor(if (granted) R.color.clr_primary else R.color.text_muted))
        }
        button.isFocusable = actionable
        button.isFocusableInTouchMode = actionable
        button.isClickable = actionable
    }

    private fun focusFirstPending() {
        listOf(remindersButton, overlayButton, laterButton)
            .firstOrNull { it.isFocusable }
            ?.requestFocus()
    }

    private fun currentFocus(): View? = dialog.currentFocus

    private fun openExactAlarmSettings() {
        val intent = OemSettingsNavigator.resolveExactAlarmIntent(activity) ?: return
        ReminderReliabilityHelper.markSetupInProgress(activity)
        startSettings(intent)
    }

    private fun openOverlaySettings() {
        val intent = TvBackgroundLaunch.overlaySettingsIntent(activity) ?: return
        startSettings(intent)
    }

    private fun startSettings(intent: Intent) {
        runCatching { activity.startActivity(intent) }
    }

    /** "Ahora no": mismo efecto que en los diálogos anteriores, solo para lo que siga pendiente. */
    private fun silencePending() {
        if (needsExactAlarms(activity)) ReminderReliabilityHelper.markSetupDismissed(activity)
        if (!TvBackgroundLaunch.canLaunchFromBackground(activity)) {
            TramaApplication.from(activity).container.tvDevicePrefs.reminderOverlayPromptDismissed = true
        }
    }

    private fun wireDpadCenter(button: TextView) {
        button.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (button.isClickable) button.performClick()
                    true
                }
                else -> false
            }
        }
    }

    companion object {

        /**
         * Muestra la pantalla si hay algún permiso que proponer; con los dos concedidos (o
         * silenciados) no muestra nada. Devuelve el diálogo abierto, o null.
         */
        fun showIfNeeded(activity: Activity, includeOverlay: Boolean): TvPermissionsDialog? {
            if (activity.isFinishing || activity.isDestroyed) return null
            val proposeExactAlarms = ReminderReliabilityHelper.shouldPrompt(activity) &&
                needsExactAlarms(activity) &&
                OemSettingsNavigator.resolveExactAlarmIntent(activity) != null
            val proposeOverlay = includeOverlay &&
                !TvBackgroundLaunch.canLaunchFromBackground(activity) &&
                !TramaApplication.from(activity).container.tvDevicePrefs.reminderOverlayPromptDismissed &&
                TvBackgroundLaunch.overlaySettingsIntent(activity) != null
            if (!proposeExactAlarms && !proposeOverlay) return null
            return TvPermissionsDialog(activity).also { it.show() }
        }

        private fun needsExactAlarms(activity: Activity): Boolean =
            ReminderReliabilityHelper.getSetupStatus(activity).needsExactAlarms

        private fun hasPendingPermission(activity: Activity): Boolean {
            val exactPending = needsExactAlarms(activity) &&
                OemSettingsNavigator.resolveExactAlarmIntent(activity) != null
            val overlayPending = !TvBackgroundLaunch.canLaunchFromBackground(activity) &&
                TvBackgroundLaunch.overlaySettingsIntent(activity) != null
            return exactPending || overlayPending
        }
    }
}
