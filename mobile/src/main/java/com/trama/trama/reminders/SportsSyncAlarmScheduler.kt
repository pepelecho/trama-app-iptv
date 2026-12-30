package com.trama.trama.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.trama.trama.core.util.TramaLog

/**
 * Refresca la agenda deportiva (y resincroniza sus recordatorios) usando
 * AlarmManager (setExactAndAllowWhileIdle, exento de Doze) en vez de
 * depender solo de WorkManager (SportsUpdateScheduler) - los fabricantes
 * (Xiaomi/Huawei/Samsung...) matan los PeriodicWorkRequest sin avisar
 * cuando consideran que la app "no se usa", pero las alarmas del sistema
 * son el mismo mecanismo que ya usa ReminderScheduler para la alarma de
 * respaldo de los recordatorios reales - probado y fiable en este mismo
 * proyecto. La alarma se reprograma a sí misma cada vez que se dispara
 * (ver SportsSyncAlarmReceiver), así que solo hace falta armar la primera.
 */
object SportsSyncAlarmScheduler {

    private const val INTERVAL_MS = 60 * 60 * 1000L // 1h, misma cadencia que el WorkManager que complementa

    fun scheduleNext(context: Context, delayMs: Long = INTERVAL_MS) {
        if (!ExactAlarmHelper.canScheduleExactAlarms(context)) return
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

        runCatching {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + delayMs,
                pendingIntent(context)
            )
        }.onFailure { error ->
            TramaLog.w(TAG, "No se pudo programar la alarma de sincronización deportiva", error)
        }
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, SportsSyncAlarmReceiver::class.java).apply {
            action = SportsSyncAlarmContract.ACTION_SYNC
        }
        return PendingIntent.getBroadcast(
            context,
            SportsSyncAlarmContract.REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private const val TAG = "SportsSyncAlarmScheduler"
}
