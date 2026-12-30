package com.trama.trama.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.AppLocale
import com.trama.trama.data.worker.TvWakeWatchScheduler

/**
 * Arranque del televisor (`BOOT_COMPLETED`), solo en Android TV:
 *  - "Abrir al encender": abre `TvMainActivity` (necesita el permiso de [TvBackgroundLaunch]).
 *  - "Abrir tras despertar del modo suspensión": arranca [TvWakeWatchService], que es quien
 *    escucha `SCREEN_ON` mientras la opción esté activa.
 */
class TvBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!AppLocale.isTelevision(context)) return
        val prefs = TramaApplication.from(context).container.tvDevicePrefs
        // Primero lo que el usuario está esperando ver: pedir la pantalla. Arrancar el servicio
        // vigilante e inicializar WorkManager cuesta décimas de segundo con el sistema todavía
        // arrancando, y antes iban por delante del startActivity.
        if (prefs.openOnBoot) TvBackgroundLaunch.launchHome(context, reason = "encendido")
        if (prefs.openAfterWake) {
            TvWakeWatchService.start(context)
            TvWakeWatchScheduler.ensureScheduled(context)
        }
    }
}
