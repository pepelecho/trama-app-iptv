package com.trama.trama.parental

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object ParentalControlGate {

    /** Diálogo de PIN de canal en pantalla, si lo hay (débil: no retener la Activity). */
    private var pendingChannelDialog: java.lang.ref.WeakReference<androidx.appcompat.app.AlertDialog>? = null

    /**
     * Cierra el diálogo de PIN de canal pendiente, si lo hay, como si el usuario lo hubiera
     * cancelado (se invoca su `onDenied`). Lo usa el reproductor al zapear a otro canal mientras
     * se pedía el PIN del anterior, para no apilar un diálogo por cada pulsación.
     */
    fun cancelPendingChannelAccess() {
        val dialog = pendingChannelDialog?.get() ?: return
        pendingChannelDialog = null
        if (dialog.isShowing) dialog.cancel()
    }

    fun requestSettingsAccess(
        activity: FragmentActivity,
        onGranted: () -> Unit,
        onDenied: (() -> Unit)? = null
    ) {
        activity.lifecycleScope.launch {
            val config = TramaApplication.from(activity).container.configRepository.currentConfig()
            if (!ParentalControlEvaluator.requiresSettingsPin(config)) {
                onGranted()
                return@launch
            }
            showVerifyDialog(
                activity = activity,
                config = config,
                channelTitle = null,
                onGranted = onGranted,
                onDenied = onDenied
            )
        }
    }

    fun requestChannelAccess(
        activity: FragmentActivity,
        channel: PlayerChannelItem?,
        channelTitle: String? = channel?.title,
        onGranted: () -> Unit,
        onDenied: (() -> Unit)? = null
    ) {
        activity.lifecycleScope.launch {
            val config = TramaApplication.from(activity).container.configRepository.currentConfig()
            // Desprotegido, o protegido con autorización de sesión vigente: sin diálogo.
            if (ParentalControlEvaluator.canPlayChannel(config, channel)) {
                onGranted()
                return@launch
            }
            showVerifyDialog(
                activity = activity,
                config = config,
                channelTitle = channelTitle ?: channel?.title,
                onGranted = {
                    // PIN correcto: la autorización queda en la sesión (cuánto dura lo decide
                    // la configuración "Volver a pedir el PIN cuando").
                    ParentalControlSession.authorize(channel)
                    onGranted()
                },
                onDenied = onDenied
            )
        }
    }

    private suspend fun showVerifyDialog(
        activity: FragmentActivity,
        config: AppConfig,
        channelTitle: String?,
        onGranted: () -> Unit,
        onDenied: (() -> Unit)?
    ) {
        val storedPin = config.parentalPin
        if (!ParentalPinValidator.isValid(storedPin)) {
            withContext(Dispatchers.Main) { onDenied?.invoke() }
            return
        }
        val message = if (channelTitle.isNullOrBlank()) {
            activity.getString(R.string.parental_pin_verify_message)
        } else {
            activity.getString(R.string.parental_pin_channel_message, channelTitle)
        }
        withContext(Dispatchers.Main) {
            // Solo puede haber un PIN de canal en pantalla: el anterior (si lo hubiera) se cancela.
            cancelPendingChannelAccess()
            val dialog = ParentalPinDialog.showVerify(
                activity = activity,
                storedPin = storedPin!!,
                message = message,
                onSuccess = onGranted,
                onCancel = onDenied
            )
            pendingChannelDialog = dialog?.let { java.lang.ref.WeakReference(it) }
            dialog?.setOnDismissListener {
                if (pendingChannelDialog?.get() === dialog) pendingChannelDialog = null
            }
        }
    }
}
