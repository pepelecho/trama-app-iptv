package com.trama.trama.ui.androidtv.reminders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.trama.trama.core.util.TramaLog
import com.trama.trama.tv.TvBackgroundLaunch

/**
 * Las dos formas de enseñar el aviso de recordatorio cuando Trama NO está en primer plano (quién
 * usa cuál lo decide [TvReminderPresenter]):
 *
 *  - Televisor encendido y otra app a la vista: con el permiso, el aviso flotante de
 *    [TvReminderPresenter]; sin él, solo el `fullScreenIntent` ([fullScreenPendingIntent]) hacia
 *    [TvReminderAlertActivity], una ventana transparente con la franja del aviso.
 *  - Televisor en suspensión, con Otros / Recordatorios / "Despertar tras el modo de suspensión":
 *    [wakeAndOpenTrama]. Enciende la pantalla con [TvReminderWakeActivity] (una Activity con
 *    `turnScreenOn`: lo único que despierta de forma fiable) y esta pone Trama delante
 *    (`TvBackgroundLaunch.openAfterReminderWake`: Inicio en la instancia que ya existe, sin lanzar
 *    otra): si está activo "Abrir el último canal" acaba en el reproductor y, si no, en Inicio; el
 *    aviso sale encima, como cualquier aviso dentro de la app.
 *    El wake lock va de refuerzo: desde Android 14 solo enciende la pantalla si la app declara
 *    `TURN_SCREEN_ON`, y aun así depende del dispositivo. El One-Touch-Play de CEC que enciende
 *    el televisor lo manda el propio Google TV al despertar.
 *
 * Abrir una Activity desde segundo plano solo pasa el filtro de Android si Trama tiene "Mostrar
 * sobre otras apps". Sin ese permiso queda el `fullScreenIntent` de la notificación
 * ([fullScreenPendingIntent]), que el sistema lanza si concede `USE_FULL_SCREEN_INTENT`; por eso
 * solo se pone cuando falta el permiso: con las dos vías a la vez, Inicio recibiría dos arranques
 * automáticos y abriría el último canal dos veces.
 */
object TvReminderWaker {

    private const val TAG = "TvReminderWaker"

    /** Cubre el arranque de Trama y la cuenta atrás del aviso: sin esto la pantalla recién
     *  despertada podría volver a apagarse antes de que el usuario llegue a verlo. */
    private const val WAKE_LOCK_MS = 60_000L

    /** `null` = no hace falta (hay permiso para abrir la Activity directamente). */
    fun fullScreenPendingIntent(context: Context, alert: TvReminderAlert, deviceAsleep: Boolean): PendingIntent? {
        if (TvBackgroundLaunch.canLaunchFromBackground(context)) return null
        val intent = if (deviceAsleep) {
            TvReminderWakeActivity.createIntent(context)
        } else {
            TvReminderAlertActivity.createIntent(context, alert)
        }
        return PendingIntent.getActivity(
            context,
            "tv_alert_${alert.itemKey}".hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun wakeAndOpenTrama(context: Context): Boolean {
        acquireScreenWakeLock(context)
        return launch(context, TvReminderWakeActivity.createIntent(context))
    }

    private fun acquireScreenWakeLock(context: Context) {
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val lock = powerManager.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "trama:reminderWake"
        )
        runCatching { lock.acquire(WAKE_LOCK_MS) }
            .onFailure { TramaLog.w(TAG, "No se pudo tomar el wake lock de despertar", it) }
    }

    private fun launch(context: Context, intent: Intent): Boolean {
        if (!TvBackgroundLaunch.canLaunchFromBackground(context)) {
            TramaLog.w(TAG, "Sin permiso de mostrar sobre otras apps: queda solo la vía fullScreenIntent")
            return false
        }
        return runCatching { context.startActivity(intent) }
            .onSuccess { TramaLog.d(TAG, "Abierta ${intent.component?.shortClassName} por un recordatorio") }
            .onFailure { TramaLog.w(TAG, "No se pudo abrir la pantalla del aviso de recordatorio", it) }
            .isSuccess
    }
}
