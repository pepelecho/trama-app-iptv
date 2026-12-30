package com.trama.trama.data.local

import android.content.Context
import androidx.core.content.edit

/**
 * Preferencias EXCLUSIVAS de Android TV y ligadas al dispositivo (arranque automático, despertar
 * del modo suspensión). Viven en SharedPreferences y no en `AppConfig`/Room para no necesitar
 * migraciones de la base de datos de ajustes. Las tres OPCIONES (no el estado de más abajo) van en
 * el respaldo, tal cual, con `TvDeviceSettingsBackupHandler`.
 */
class TvDevicePrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** General: "Abrir al encender", arrancar Trama al encender el televisor (BOOT_COMPLETED). */
    var openOnBoot: Boolean
        get() = prefs.getBoolean(KEY_OPEN_ON_BOOT, false)
        set(value) = prefs.edit { putBoolean(KEY_OPEN_ON_BOOT, value) }

    /** General: "Abrir tras despertar del modo suspensión" (servicio que escucha SCREEN_ON). */
    var openAfterWake: Boolean
        get() = prefs.getBoolean(KEY_OPEN_AFTER_WAKE, false)
        set(value) = prefs.edit { putBoolean(KEY_OPEN_AFTER_WAKE, value) }

    /** Otros / Recordatorios: "Despertar tras el modo de suspensión" al saltar un recordatorio. */
    var reminderWakeFromSleep: Boolean
        get() = prefs.getBoolean(KEY_REMINDER_WAKE, false)
        set(value) = prefs.edit { putBoolean(KEY_REMINDER_WAKE, value) }

    /** El usuario dijo "Ahora no" al permiso para mostrar recordatorios fuera de Trama (TvReminderOverlayPrompt). */
    var reminderOverlayPromptDismissed: Boolean
        get() = prefs.getBoolean(KEY_REMINDER_OVERLAY_DISMISSED, false)
        set(value) = prefs.edit { putBoolean(KEY_REMINDER_OVERLAY_DISMISSED, value) }

    /**
     * Estado, no ajuste (ver `AppLifecycle`): hubo una suspensión con Trama abierta y la próxima
     * vez que vuelva a verse debe empezar en Inicio. Persistente para que sobreviva a que Android
     * destruya el proceso mientras el televisor duerme.
     */
    var pendingHomeAfterSuspend: Boolean
        get() = prefs.getBoolean(KEY_PENDING_HOME_AFTER_SUSPEND, false)
        set(value) = prefs.edit { putBoolean(KEY_PENDING_HOME_AFTER_SUSPEND, value) }

    /**
     * Estado (ver `AppLifecycle`): instante (`SystemClock.elapsedRealtime`, cuenta también el
     * tiempo dormido) de la PRIMERA suspensión desde la última vez que Trama estuvo a la vista;
     * 0 = ninguna pendiente de decidir. Persistente: la duración se mide al volver, quizá en otro proceso.
     */
    var suspendedAtElapsedMs: Long
        get() = prefs.getLong(KEY_SUSPENDED_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_SUSPENDED_AT, value) }

    /**
     * Estado, ligado a [suspendedAtElapsedMs]: la suspensión apuntada cerró un canal protegido con
     * "Abrir tras despertar" desactivada, así que al volver NO se abre ningún canal. Persistente
     * como ella: con esa opción desactivada nada mantiene vivo el proceso mientras el televisor duerme.
     */
    var noAutoLaunchAfterSuspend: Boolean
        get() = prefs.getBoolean(KEY_NO_AUTO_LAUNCH_AFTER_SUSPEND, false)
        set(value) = prefs.edit { putBoolean(KEY_NO_AUTO_LAUNCH_AFTER_SUSPEND, value) }

    /** Estado: instante (`elapsedRealtime`) en que Trama pasó por última vez a segundo plano. */
    var backgroundedAtElapsedMs: Long
        get() = prefs.getLong(KEY_BACKGROUNDED_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_BACKGROUNDED_AT, value) }

    companion object {
        private const val PREFS_NAME = "tv_device_prefs"
        private const val KEY_SUSPENDED_AT = "suspended_at_elapsed_ms"
        private const val KEY_BACKGROUNDED_AT = "backgrounded_at_elapsed_ms"
        private const val KEY_NO_AUTO_LAUNCH_AFTER_SUSPEND = "no_auto_launch_after_suspend"
        private const val KEY_PENDING_HOME_AFTER_SUSPEND = "pending_home_after_suspend"
        private const val KEY_REMINDER_OVERLAY_DISMISSED = "reminder_overlay_prompt_dismissed"
        private const val KEY_OPEN_ON_BOOT = "open_on_boot"
        private const val KEY_OPEN_AFTER_WAKE = "open_after_wake"
        private const val KEY_REMINDER_WAKE = "reminder_wake_from_sleep"
    }
}
