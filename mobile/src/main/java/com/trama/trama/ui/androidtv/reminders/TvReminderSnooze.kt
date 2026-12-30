package com.trama.trama.ui.androidtv.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.trama.trama.core.util.TramaLog
import com.trama.trama.TramaApplication
import com.trama.trama.reminders.ExactAlarmHelper
import com.trama.trama.reminders.ReminderDeliveryGate
import com.trama.trama.reminders.ReminderDeliveryService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "Posponer" del aviso de recordatorio de Android TV: vuelve a mostrarlo [SNOOZE_MS] después.
 *
 * Lo normal es que el posponer quede GUARDADO en el propio recordatorio de "Mi lista"
 * (`TvReminderPresenter.snooze`) y lo entregue la alarma de siempre; aquí solo queda el
 * temporizador que lo hace puntual ([scheduleInProcessDelivery]). [schedule] es la vía de
 * respaldo para cuando la entrada ya no existe: el aviso completo viaja dentro del PendingIntent
 * de la alarma ([TvReminderAlert.writeTo]).
 *
 * En la vía de respaldo, dos relojes para el mismo aviso, el primero que salte anula al otro (ambos corren en el hilo
 * principal, no hay carrera):
 *  - Alarma del sistema (`RTC_WAKEUP`): funciona con Trama cerrada o el televisor en suspensión.
 *    Exacta si hay permiso de alarmas exactas; si no, la inexacta puede retrasarse unos minutos.
 *  - Temporizador en el proceso: puntual aunque falte ese permiso, mientras Trama siga abierta
 *    (el caso normal: el usuario pospone porque está viendo otra cosa en Trama).
 */
object TvReminderSnooze {

    private const val TAG = "TvReminderSnooze"
    const val ACTION_FIRE = "com.trama.trama.ui.androidtv.reminders.ACTION_SNOOZE_FIRE"
    const val SNOOZE_MS = 5 * 60 * 1000L

    private val handler = Handler(Looper.getMainLooper())
    private val inProcessTimers = HashMap<String, Runnable>()

    fun schedule(context: Context, alert: TvReminderAlert) {
        val appContext = context.applicationContext
        cancel(appContext, alert.itemKey)

        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
        val triggerAtMs = System.currentTimeMillis() + SNOOZE_MS
        val fireIntent = pendingIntent(appContext, alert.itemKey, alert)
        runCatching {
            if (ExactAlarmHelper.canScheduleExactAlarms(appContext)) {
                alarmManager?.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, fireIntent)
            } else {
                alarmManager?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, fireIntent)
            }
        }.onFailure { TramaLog.w(TAG, "No se pudo programar la alarma de \"Posponer\"", it) }

        val timer = Runnable {
            inProcessTimers.remove(alert.itemKey)
            alarmManager?.cancel(fireIntent)
            TvReminderPresenter.present(appContext, alert)
        }
        inProcessTimers[alert.itemKey] = timer
        handler.postDelayed(timer, SNOOZE_MS)
    }

    /**
     * Posponer GUARDADO en "Mi lista" (la vía normal): la alarma del recordatorio ya lo entrega;
     * esto solo lo hace puntual mientras Trama siga abierta (sin permiso de alarmas exactas la
     * alarma puede llegar unos minutos tarde). Entrega por el camino de siempre, con su guarda de
     * duplicados: lo que llegue después (la alarma) ya no encuentra nada pendiente.
     */
    fun scheduleInProcessDelivery(context: Context, alert: TvReminderAlert, atMs: Long) {
        val appContext = context.applicationContext
        inProcessTimers.remove(alert.itemKey)?.let(handler::removeCallbacks)
        val timer = Runnable {
            inProcessTimers.remove(alert.itemKey)
            if (!ReminderDeliveryGate.shouldDeliver(appContext, alert.itemKey)) return@Runnable
            if (!ReminderDeliveryGate.tryClaim(appContext, alert.itemKey)) return@Runnable
            TramaApplication.from(appContext).container.applicationScope.launch(Dispatchers.IO) {
                runCatching {
                    ReminderDeliveryService.deliverReminder(appContext, alert.itemKey, alert.title, alert.body)
                }.onFailure { TramaLog.w(TAG, "No se pudo entregar el aviso pospuesto", it) }
            }
        }
        inProcessTimers[alert.itemKey] = timer
        handler.postDelayed(timer, (atMs - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    fun cancel(context: Context, itemKey: String) {
        inProcessTimers.remove(itemKey)?.let(handler::removeCallbacks)
        context.getSystemService(AlarmManager::class.java)
            ?.cancel(pendingIntent(context.applicationContext, itemKey, alert = null))
    }

    private fun onAlarmFired(context: Context, alert: TvReminderAlert) {
        inProcessTimers.remove(alert.itemKey)?.let(handler::removeCallbacks)
        TvReminderPresenter.present(context.applicationContext, alert)
    }

    private fun pendingIntent(context: Context, itemKey: String, alert: TvReminderAlert?): PendingIntent {
        val intent = Intent(context, Receiver::class.java).apply {
            action = ACTION_FIRE
            alert?.writeTo(this)
        }
        return PendingIntent.getBroadcast(
            context,
            "tv_snooze_$itemKey".hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action != ACTION_FIRE) return
            val alert = TvReminderAlert.fromIntent(intent) ?: return
            onAlarmFired(context, alert)
        }
    }
}
