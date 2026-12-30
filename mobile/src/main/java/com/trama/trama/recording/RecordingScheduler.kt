package com.trama.trama.recording

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.repository.RecordingRepository
import com.trama.trama.reminders.ExactAlarmHelper
import com.trama.trama.ui.launch.RootActivityLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RecordingScheduler(
    private val appContext: Context,
    private val recordingRepository: RecordingRepository
) {
    private val alarmManager =
        appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private val prefs =
        appContext.getSharedPreferences(RecordingAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun syncWithDatabase() = withContext(Dispatchers.IO) {
        RecordingNotificationHelper.ensureChannel(appContext)
        val now = System.currentTimeMillis()
        val scheduled = recordingRepository.getScheduled()
        val activeIds = scheduled.map { it.id }.toSet()
        val storedIds = scheduledIds().toMutableSet()
        storedIds.filterNot { it in activeIds }.forEach { cancelAlarm(it) }
        scheduled.forEach { entity ->
            if (!entity.enabled) return@forEach
            if (entity.startAtEpochMs <= now) {
                RecordingServiceLauncher.startScheduledRecording(appContext, entity.id)
            } else {
                scheduleAlarm(entity)
            }
        }
    }

    fun scheduleAlarm(entity: ScheduledRecordingEntity) {
        if (!entity.enabled) return
        val triggerAt = entity.startAtEpochMs.coerceAtLeast(System.currentTimeMillis() + 500L)
        val intent = Intent(appContext, RecordingAlarmReceiver::class.java).apply {
            action = RecordingAlarmContract.ACTION_START
            putExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, entity.id)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            requestCode(entity.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showIntent = showPendingIntent(entity.id)
        runCatching {
            if (ExactAlarmHelper.canScheduleExactAlarms(appContext)) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            } else {
                val alarmInfo = AlarmManager.AlarmClockInfo(triggerAt, showIntent)
                alarmManager.setAlarmClock(alarmInfo, pendingIntent)
            }
        }.onFailure { error ->
            TramaLog.w(TAG, "No se pudo programar la grabación ${entity.id}", error)
        }
        val updated = scheduledIds().toMutableSet()
        updated.add(entity.id)
        saveScheduledIds(updated)
    }

    fun cancelAlarm(recordingId: Long) {
        val intent = Intent(appContext, RecordingAlarmReceiver::class.java).apply {
            action = RecordingAlarmContract.ACTION_START
            putExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, recordingId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            requestCode(recordingId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
        val updated = scheduledIds().toMutableSet()
        updated.remove(recordingId)
        saveScheduledIds(updated)
    }

    private fun requestCode(recordingId: Long): Int = (recordingId % Int.MAX_VALUE).toInt()

    private fun showPendingIntent(recordingId: Long): PendingIntent {
        val intent = RootActivityLaunch.intent(appContext).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            ("recording_show_$recordingId").hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun scheduledIds(): Set<Long> =
        prefs.getStringSet(RecordingAlarmContract.KEY_SCHEDULED, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    private fun saveScheduledIds(ids: Set<Long>) {
        prefs.edit {
            putStringSet(
                RecordingAlarmContract.KEY_SCHEDULED,
                ids.map { it.toString() }.toSet()
            )
        }
    }

    companion object {
        private const val TAG = "RecordingScheduler"
    }
}
