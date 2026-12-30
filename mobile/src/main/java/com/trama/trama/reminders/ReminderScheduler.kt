package com.trama.trama.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.trama.trama.R
import android.os.Build
import androidx.core.content.edit
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.TramaLog
import com.trama.trama.ui.launch.RootActivityLaunch
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.model.mylist.TvListEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ReminderScheduler(
    private val appContext: Context,
    private val myListRepository: MyListRepository,
    private val configRepository: ConfigRepository,
    /**
     * Hasta cuándo se conserva un programa guardado que ya terminó (catch-up disponible); `null` =
     * se quita al terminar. Ver `MyListProgramAvailability`.
     */
    private val programExpiresAt: suspend (TvListEntry) -> Long? = { null }
) {

    private val alarmManager: AlarmManager =
        appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private val prefs =
        appContext.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun syncWithDatabase() = withContext(Dispatchers.IO) {
        ReminderNotificationHelper.ensureChannel(appContext)

        myListRepository.migrateLegacySportsReminders()

        myListRepository.removeExpiredEntries(programExpiresAt = programExpiresAt).forEach { expiredKey ->
            cancelByKey(expiredKey)
        }

        val specs = loadSpecs()
        val activeKeys = specs.map { it.itemKey }.toSet()
        val scheduledKeys = scheduledKeys().toMutableSet()

        scheduledKeys.filterNot { it in activeKeys }.forEach { staleKey ->
            cancelByKey(staleKey)
        }

        // loadSpecs() ya deja fireAtMs listo para programar: si el aviso previo configurado
        // (p.ej. "avisar 30 min antes") ya venció para el evento, lo adelanta a "ahora mismo"
        // en vez de descartar el recordatorio. Tras entregarlo, ReminderDeliveryService lo marca
        // como avisado (sigue en "Mi lista" hasta que termine) y loadSpecs() ya no lo programa,
        // salvo que se posponga.
        specs.forEach { spec -> schedule(spec) }
    }

    fun cancelByKey(itemKey: String) {
        alarmManager.cancel(firePendingIntent(itemKey, isBackup = false))
        alarmManager.cancel(firePendingIntent(itemKey, isBackup = true))
        alarmManager.cancel(showPendingIntent(itemKey))
        val updated = scheduledKeys().toMutableSet()
        if (updated.remove(itemKey)) {
            saveScheduledKeys(updated)
        }
    }

    private fun schedule(spec: ReminderAlarmSpec) {
        val triggerAtMs = spec.fireAtMs
        val showIntent = showPendingIntent(spec.itemKey)
        val fireIntent = firePendingIntent(spec.itemKey, spec, isBackup = false)

        runCatching {
            val alarmInfo = AlarmManager.AlarmClockInfo(triggerAtMs, showIntent)
            alarmManager.setAlarmClock(alarmInfo, fireIntent)
        }.onFailure { error ->
            TramaLog.w(TAG, "No se pudo programar la alarma principal", error)
        }

        scheduleBackupAlarm(spec)

        val updated = scheduledKeys().toMutableSet()
        updated.add(spec.itemKey)
        saveScheduledKeys(updated)
    }

    private fun scheduleBackupAlarm(spec: ReminderAlarmSpec) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !ExactAlarmHelper.canScheduleExactAlarms(appContext)
        ) {
            // Solo TV: sin el permiso de alarmas exactas (en Android 14 viene denegado y en TV el
            // usuario puede haber dicho "Ahora no" a TvExactAlarmPrompt) la alarma principal
            // tampoco se programa, y el recordatorio no saltaba NUNCA. Una alarma inexacta puede
            // retrasarse unos minutos, pero salta. cancelByKey() la cancela igual (mismo intent).
            if (AppLocale.isTelevision(appContext)) {
                runCatching {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        spec.fireAtMs,
                        firePendingIntent(spec.itemKey, spec, isBackup = true)
                    )
                }.onFailure { error ->
                    TramaLog.w(TAG, "No se pudo programar la alarma inexacta de respaldo", error)
                }
            }
            return
        }

        val backupIntent = firePendingIntent(spec.itemKey, spec, isBackup = true)
        runCatching {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                spec.fireAtMs,
                backupIntent
            )
        }.onFailure { error ->
            TramaLog.w(TAG, "No se pudo programar la alarma de respaldo", error)
        }
    }

    private fun firePendingIntent(
        itemKey: String,
        spec: ReminderAlarmSpec? = null,
        isBackup: Boolean
    ): PendingIntent {
        val intent = Intent(appContext, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmContract.ACTION_FIRE
            putExtra(ReminderAlarmContract.EXTRA_ITEM_KEY, itemKey)
            putExtra(ReminderAlarmContract.EXTRA_IS_BACKUP, isBackup)
            spec?.let {
                putExtra(ReminderAlarmContract.EXTRA_TITLE, it.title)
                putExtra(ReminderAlarmContract.EXTRA_BODY, it.body)
            }
        }
        val requestCode = itemKey.hashCode() +
            if (isBackup) ReminderAlarmContract.BACKUP_REQUEST_CODE_OFFSET else 0
        return PendingIntent.getBroadcast(
            appContext,
            requestCode,
            intent,
            pendingIntentFlags()
        )
    }

    private fun showPendingIntent(itemKey: String): PendingIntent {
        // Pantalla principal de la plataforma (TvMainActivity en TV, MainActivity en móvil), con el
        // mismo intent que el launcher: ver RootActivityLaunch.
        val intent = RootActivityLaunch.intent(appContext).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            ("show_$itemKey").hashCode(),
            intent,
            pendingIntentFlags()
        )
    }

    private fun scheduledKeys(): Set<String> =
        prefs.getStringSet(ReminderAlarmContract.KEY_SCHEDULED, emptySet()).orEmpty()

    private fun saveScheduledKeys(keys: Set<String>) {
        prefs.edit { putStringSet(ReminderAlarmContract.KEY_SCHEDULED, keys.toSet()) }
    }

    private suspend fun loadSpecs(): List<ReminderAlarmSpec> {
        val config = configRepository.currentConfig()
        val programLeadMinutes = config.programReminderMinutes
        val eventLeadMinutes = config.eventReminderMinutes
        val specs = ArrayList<ReminderAlarmSpec>()
        val now = System.currentTimeMillis()

        myListRepository.getTvReminderEntriesWithKeys().forEach { (itemKey, entry) ->
            val isSports = SportsReminderSupport.isSportsReminderKey(itemKey)
            val leadMinutes = if (isSports) eventLeadMinutes else programLeadMinutes

            val fireAtMs = when {
                // "Posponer": a su hora (si ya pasó, p. ej. el aparato estuvo apagado, ahora mismo).
                entry.snoozedUntilMs > 0L -> maxOf(entry.snoozedUntilMs, now + INSTANT_FIRE_DELAY_MS)
                // Ya avisado: sigue en "Mi lista" (en emisión) pero no vuelve a sonar.
                entry.notifiedAtMs > 0L -> return@forEach
                // El programa ya empezó sin que llegara a avisar (aparato apagado, Trama cerrada a
                // la fuerza...): no se avisa tarde; queda en la lista como "en emisión".
                entry.startTime <= now -> {
                    myListRepository.markReminderNotified(itemKey, now)
                    return@forEach
                }
                else -> {
                    val idealFireAtMs = ReminderTimingResolver.fireTimeForTv(entry, leadMinutes)
                    // Si el aviso previo configurado ya venció para este evento (se añadió el
                    // recordatorio con menos tiempo restante que el aviso configurado), se
                    // adelanta a "ahora mismo" en vez de perderse. El mensaje usa el tiempo REAL
                    // que queda hasta el evento, no el aviso configurado, para no decir p.ej.
                    // "en 30 min" cuando en realidad quedan 20.
                    if (ReminderTimingResolver.isSchedulable(idealFireAtMs, now)) {
                        idealFireAtMs
                    } else {
                        now + INSTANT_FIRE_DELAY_MS
                    }
                }
            }
            val remainingMinutes = ((entry.startTime - fireAtMs) / MS_PER_MINUTE).coerceAtLeast(0L).toInt()

            specs += ReminderAlarmSpec(
                itemKey = itemKey,
                kind = if (isSports) ReminderKind.SPORTS_EVENT else ReminderKind.TV_PROGRAM,
                fireAtMs = fireAtMs,
                title = entry.programName,
                body = if (isSports) {
                    sportsNotificationBody(entry, remainingMinutes)
                } else {
                    tvNotificationBody(entry.channelName, remainingMinutes)
                }
            )
        }

        return specs
    }

    private fun tvNotificationBody(channelName: String, leadMinutes: Int): String {
        return if (leadMinutes <= 0) {
            appContext.getString(R.string.reminder_notification_tv_body_now, channelName)
        } else {
            appContext.getString(
                R.string.reminder_notification_tv_body_before,
                leadMinutes,
                channelName
            )
        }
    }

    private fun sportsNotificationBody(entry: TvListEntry, leadMinutes: Int): String {
        val channelNames = entry.channelName.ifBlank { entry.programDescription.orEmpty() }
        return if (leadMinutes <= 0) {
            appContext.getString(R.string.reminder_notification_sports_body_now, channelNames)
        } else {
            appContext.getString(
                R.string.reminder_notification_sports_body_before,
                leadMinutes,
                channelNames
            )
        }
    }

    private fun pendingIntentFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    companion object {
        private const val TAG = "ReminderScheduler"
        private const val INSTANT_FIRE_DELAY_MS = 1_000L
        private const val MS_PER_MINUTE = 60_000L
    }
}
