package com.trama.trama.reminders

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trama.trama.TramaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            // El usuario acaba de conceder "Alarmas y recordatorios" (SCHEDULE_EXACT_ALARM) en
            // Ajustes: rearmar para que las alarmas de respaldo exactas, que se saltaron sin el
            // permiso (ReminderScheduler.scheduleBackupAlarm), queden programadas.
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Unit
            else -> return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                TramaApplication.from(context).container.reminderScheduler.syncWithDatabase()
            } finally {
                // Las alarmas de AlarmManager no sobreviven a un reinicio del
                // dispositivo - hay que rearmar la sincronización deportiva aquí,
                // igual que se rearman los recordatorios de arriba.
                SportsSyncAlarmScheduler.scheduleNext(context)
                pendingResult.finish()
            }
        }
    }
}
