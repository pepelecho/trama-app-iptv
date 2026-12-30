package com.trama.trama.ui.androidtv.reminders

import android.app.Activity
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.tv.TvBackgroundLaunch
import com.trama.trama.ui.androidtv.options.TvOptionsConfirmDialog

/**
 * Permiso "Mostrar sobre otras aplicaciones" para los recordatorios de Android TV.
 *
 * Con Trama a la vista el aviso es un diálogo y no necesita nada. Pero si el recordatorio salta
 * mientras el usuario está en OTRA app o en el inicio de Google TV, el aviso es una Activity
 * ([TvReminderAlertActivity]) que Trama abre desde segundo plano, y Android solo lo permite con
 * este permiso ([TvBackgroundLaunch]). Sin él el recordatorio se queda en una notificación del
 * sistema, que en Google TV no se ve. Antes solo se pedía al activar "Despertar tras el modo de
 * suspensión", así que quien no usara esa opción nunca llegaba a concederlo.
 *
 * Al arrancar y al activar un recordatorio se propone junto al de alarmas exactas en la pantalla
 * única [TvPermissionsDialog]; este diálogo suelto queda para Opciones, Otros, Recordatorios.
 * "Ahora no" lo silencia.
 */
object TvReminderOverlayPrompt {

    /** Devuelve si se mostró el diálogo. [force] = lo pide el usuario desde Opciones: ignora "Ahora no". */
    fun showIfNeeded(activity: Activity, force: Boolean = false): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        if (TvBackgroundLaunch.canLaunchFromBackground(activity)) return false
        val prefs = TramaApplication.from(activity).container.tvDevicePrefs
        if (!force && prefs.reminderOverlayPromptDismissed) return false
        // Dispositivo sin pantalla de ajustes para este permiso: no hay nada que ofrecer.
        val settingsIntent = TvBackgroundLaunch.overlaySettingsIntent(activity)
        if (settingsIntent == null && !force) return false

        TvOptionsConfirmDialog.show(
            context = activity,
            title = activity.getString(R.string.tv_background_launch_permission_title),
            message = activity.getString(
                if (settingsIntent != null) R.string.tv_reminder_overlay_prompt_message
                else R.string.tv_background_launch_permission_unavailable
            ),
            negativeLabel = activity.getString(R.string.reminder_reliability_later_button),
            positiveLabel = activity.getString(
                if (settingsIntent != null) R.string.recording_storage_open_settings else android.R.string.ok
            ),
            onNegative = { prefs.reminderOverlayPromptDismissed = true }
        ) {
            settingsIntent?.let { intent -> runCatching { activity.startActivity(intent) } }
        }
        return true
    }
}
