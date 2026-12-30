package com.trama.trama.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ReminderAlarmContract.ACTION_FIRE) return

        val itemKey = intent.getStringExtra(ReminderAlarmContract.EXTRA_ITEM_KEY) ?: return
        val title = intent.getStringExtra(ReminderAlarmContract.EXTRA_TITLE).orEmpty()
        val body = intent.getStringExtra(ReminderAlarmContract.EXTRA_BODY).orEmpty()
        if (title.isBlank()) return

        if (!ReminderDeliveryGate.shouldDeliver(context, itemKey)) return

        val deliveryIntent = Intent(context, ReminderDeliveryService::class.java).apply {
            action = ReminderAlarmContract.ACTION_DELIVER
            putExtra(ReminderAlarmContract.EXTRA_ITEM_KEY, itemKey)
            putExtra(ReminderAlarmContract.EXTRA_TITLE, title)
            putExtra(ReminderAlarmContract.EXTRA_BODY, body)
        }

        val isTv = AppLocale.isTelevision(context)
        // Solo TV: de las dos alarmas del mismo recordatorio (principal y respaldo, que saltan a
        // la vez) solo entrega la primera. En móvil la segunda repinta la misma notificación y no
        // se nota; en TV abría Trama y el último canal DOS veces (dos reproductores apilados y dos
        // conexiones contra paneles IPTV que solo admiten una).
        if (isTv && !ReminderDeliveryGate.tryClaim(context, itemKey)) return

        val pendingResult = goAsync()
        if (!isTv) {
            ContextCompat.startForegroundService(context, deliveryIntent)
            pendingResult.finish()
            return
        }

        // Solo TV. Sin permiso de alarmas exactas el recordatorio llega por la alarma INEXACTA de
        // respaldo (ver ReminderScheduler.scheduleBackupAlarm), y desde una alarma inexacta Android
        // 12+ no deja arrancar un servicio en primer plano con la app en segundo plano: lanza una
        // excepción. En ese caso la entrega se hace aquí mismo, dentro del margen de goAsync().
        val started = runCatching { ContextCompat.startForegroundService(context, deliveryIntent) }
        if (started.isSuccess) {
            pendingResult.finish()
            return
        }
        TramaLog.w(TAG, "Servicio de entrega rechazado: se entrega desde el receptor", started.exceptionOrNull())
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderDeliveryService.deliverReminder(appContext, itemKey, title, body)
            } catch (error: Exception) {
                TramaLog.w(TAG, "No se pudo entregar el recordatorio", error)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ReminderAlarmReceiver"
    }
}
