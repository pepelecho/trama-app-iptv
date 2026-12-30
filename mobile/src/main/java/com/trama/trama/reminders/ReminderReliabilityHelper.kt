package com.trama.trama.reminders

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.edit
import com.trama.trama.R
import com.trama.trama.core.util.NotificationPermissionHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object ReminderReliabilityHelper {

    data class SetupLaunchers(
        val notifications: ActivityResultLauncher<String>? = null,
        val settings: ActivityResultLauncher<Intent>? = null
    )

    private val setupPromptEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val setupPrompts: SharedFlow<Unit> = setupPromptEvents.asSharedFlow()

    enum class SetupStep {
        NOTIFICATIONS,
        BATTERY,
        AUTOSTART,
        EXACT_ALARMS
    }

    data class SetupStatus(
        val needsNotifications: Boolean,
        val needsBatteryUnrestricted: Boolean,
        val needsAutostart: Boolean,
        val needsExactAlarms: Boolean
    ) {
        val hasPendingIssues: Boolean =
            needsNotifications || needsBatteryUnrestricted || needsAutostart || needsExactAlarms
    }

    fun notifySetupNeededIfMissing(context: Context) {
        if (shouldPromptFirstLaunchSetup(context)) return
        if (shouldPrompt(context)) {
            setupPromptEvents.tryEmit(Unit)
        }
    }

    fun shouldPromptFirstLaunchSetup(context: Context): Boolean {
        val prefs = context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getBoolean(ReminderAlarmContract.KEY_FIRST_LAUNCH_SETUP_PROMPTED, false)
    }

    fun promptFirstLaunchSetupIfNeeded(context: Context) {
        if (!shouldPromptFirstLaunchSetup(context)) return
        markFirstLaunchSetupPrompted(context)
        if (shouldPrompt(context)) {
            setupPromptEvents.tryEmit(Unit)
        }
    }

    fun migrateFirstLaunchSetupForExistingInstall(context: Context, hasPlaylists: Boolean) {
        val prefs = context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(ReminderAlarmContract.KEY_FIRST_LAUNCH_SETUP_MIGRATED, false)) return
        prefs.edit { putBoolean(ReminderAlarmContract.KEY_FIRST_LAUNCH_SETUP_MIGRATED, true) }
        if (hasPlaylists) {
            markFirstLaunchSetupPrompted(context)
        }
    }

    private fun markFirstLaunchSetupPrompted(context: Context) {
        context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(ReminderAlarmContract.KEY_FIRST_LAUNCH_SETUP_PROMPTED, true) }
    }

    fun getSetupStatus(context: Context): SetupStatus {
        val prefs = context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
        val needsNotifications = !NotificationPermissionHelper.hasPermission(context)
        // Los recordatorios se entregan vía AlarmManager.setAlarmClock()/setExactAndAllowWhileIdle(),
        // ambos exentos de Doze por contrato de la plataforma: no dependen de que el usuario
        // desactive la optimización de batería del sistema. Se deja de pedir este paso.
        val needsBattery = false
        val needsAutostart = DeviceManufacturer.isAggressiveOem() &&
            !prefs.getBoolean(ReminderAlarmContract.KEY_OEM_AUTOSTART_OPENED, false)
        val needsExactAlarms = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !ExactAlarmHelper.canScheduleExactAlarms(context)

        return SetupStatus(
            needsNotifications = needsNotifications,
            needsBatteryUnrestricted = needsBattery,
            needsAutostart = needsAutostart,
            needsExactAlarms = needsExactAlarms
        )
    }

    fun getNextStep(status: SetupStatus): SetupStep? = when {
        status.needsNotifications -> SetupStep.NOTIFICATIONS
        status.needsExactAlarms -> SetupStep.EXACT_ALARMS
        status.needsBatteryUnrestricted -> SetupStep.BATTERY
        status.needsAutostart -> SetupStep.AUTOSTART
        else -> null
    }

    fun pendingStepCount(status: SetupStatus): Int = listOf(
        status.needsNotifications,
        status.needsExactAlarms,
        status.needsBatteryUnrestricted,
        status.needsAutostart
    ).count { it }

    fun stepButtonLabelRes(step: SetupStep): Int = when (step) {
        SetupStep.NOTIFICATIONS -> R.string.reminder_reliability_notifications_button
        SetupStep.BATTERY -> R.string.reminder_reliability_battery_button
        SetupStep.AUTOSTART -> R.string.reminder_reliability_autostart_button
        SetupStep.EXACT_ALARMS -> R.string.reminder_reliability_exact_alarm_button
    }

    fun performStep(
        activity: Activity,
        step: SetupStep,
        launchers: SetupLaunchers = SetupLaunchers()
    ) {
        when (step) {
            SetupStep.NOTIFICATIONS -> openNotificationsStep(activity, launchers)
            SetupStep.BATTERY -> launchBatteryStep(activity, launchers.settings)
            SetupStep.AUTOSTART -> launchAutostartStep(activity, launchers.settings)
            SetupStep.EXACT_ALARMS -> launchExactAlarmStep(activity, launchers.settings)
        }
    }

    fun shouldPrompt(context: Context): Boolean {
        val prefs = context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(ReminderAlarmContract.KEY_RELIABILITY_DISMISSED, false)) {
            return false
        }
        return getSetupStatus(context).hasPendingIssues
    }

    fun oemNoteRes(): Int = when (DeviceManufacturer.profile()) {
        OemProfile.XIAOMI -> R.string.reminder_reliability_oem_note_xiaomi
        OemProfile.HUAWEI -> R.string.reminder_reliability_oem_note_huawei
        OemProfile.OPPO -> R.string.reminder_reliability_oem_note_oppo
        OemProfile.VIVO -> R.string.reminder_reliability_oem_note_vivo
        OemProfile.SAMSUNG -> R.string.reminder_reliability_oem_note_samsung
        OemProfile.GENERIC -> 0
    }

    fun markSetupInProgress(context: Context) {
        context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(ReminderAlarmContract.KEY_RELIABILITY_SETUP_IN_PROGRESS, true) }
    }

    fun isSetupInProgress(context: Context): Boolean {
        return context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(ReminderAlarmContract.KEY_RELIABILITY_SETUP_IN_PROGRESS, false)
    }

    fun clearSetupInProgress(context: Context) {
        context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(ReminderAlarmContract.KEY_RELIABILITY_SETUP_IN_PROGRESS, false) }
    }

    fun markAutostartOpened(context: Context) {
        context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(ReminderAlarmContract.KEY_OEM_AUTOSTART_OPENED, true) }
    }

    fun markSetupDismissed(context: Context) {
        context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(ReminderAlarmContract.KEY_RELIABILITY_DISMISSED, true)
                putBoolean(ReminderAlarmContract.KEY_RELIABILITY_SETUP_IN_PROGRESS, false)
            }
    }

    fun resumeSetupIfNeeded(
        activity: Activity,
        launchers: SetupLaunchers = SetupLaunchers()
    ) {
        if (!isSetupInProgress(activity)) return
        activity.window?.decorView?.post {
            if (activity.isFinishing || activity.isDestroyed) return@post
            ReminderReliabilityDialog.refreshOrShow(activity, launchers)
        }
    }

    fun onSetupStepReturned(activity: Activity, launchers: SetupLaunchers = SetupLaunchers()) {
        if (!isSetupInProgress(activity)) return
        when (consumePendingSetupStep(activity)) {
            SetupStep.AUTOSTART -> markAutostartOpened(activity)
            else -> Unit
        }
        resumeSetupIfNeeded(activity, launchers)
    }

    private fun markPendingSetupStep(context: Context, step: SetupStep) {
        context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(ReminderAlarmContract.KEY_PENDING_SETUP_STEP, step.name) }
    }

    private fun consumePendingSetupStep(context: Context): SetupStep? {
        val prefs = context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
        val stepName = prefs.getString(ReminderAlarmContract.KEY_PENDING_SETUP_STEP, null) ?: return null
        prefs.edit { remove(ReminderAlarmContract.KEY_PENDING_SETUP_STEP) }
        return runCatching { SetupStep.valueOf(stepName) }.getOrNull()
    }

    private fun launchSettingsStep(
        activity: Activity,
        step: SetupStep,
        intent: Intent?,
        settingsLauncher: ActivityResultLauncher<Intent>?
    ) {
        if (intent == null) return
        markPendingSetupStep(activity, step)
        if (settingsLauncher != null) {
            settingsLauncher.launch(intent)
        } else {
            activity.startActivity(intent)
            if (step == SetupStep.AUTOSTART) {
                markAutostartOpened(activity)
            }
        }
    }

    private fun launchBatteryStep(
        activity: Activity,
        settingsLauncher: ActivityResultLauncher<Intent>?
    ) {
        val intent = BatteryOptimizationHelper.buildSettingsIntent().takeIf {
            it.resolveActivity(activity.packageManager) != null
        } ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", activity.packageName, null)
        }
        launchSettingsStep(activity, SetupStep.BATTERY, intent, settingsLauncher)
    }

    private fun launchAutostartStep(
        activity: Activity,
        settingsLauncher: ActivityResultLauncher<Intent>?
    ) {
        val intent = OemSettingsNavigator.resolveAutostartIntent(activity) ?: return
        launchSettingsStep(activity, SetupStep.AUTOSTART, intent, settingsLauncher)
    }

    private fun launchExactAlarmStep(
        activity: Activity,
        settingsLauncher: ActivityResultLauncher<Intent>?
    ) {
        val intent = OemSettingsNavigator.resolveExactAlarmIntent(activity) ?: return
        launchSettingsStep(activity, SetupStep.EXACT_ALARMS, intent, settingsLauncher)
    }

    private fun openNotificationsStep(
        activity: Activity,
        launchers: SetupLaunchers
    ) {
        val permission = NotificationPermissionHelper.permission
        if (permission != null && !NotificationPermissionHelper.hasPermission(activity)) {
            if (launchers.notifications != null) {
                markPendingSetupStep(activity, SetupStep.NOTIFICATIONS)
                launchers.notifications.launch(permission)
                return
            }
        }
        val intent = runCatching {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            }
        }.getOrNull()?.takeIf { it.resolveActivity(activity.packageManager) != null }
            ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", activity.packageName, null)
            }
        launchSettingsStep(activity, SetupStep.NOTIFICATIONS, intent, launchers.settings)
    }
}
