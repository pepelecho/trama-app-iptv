package com.trama.trama.ui.androidtv.reminders

import android.app.Activity
import com.trama.trama.reminders.ReminderReliabilityHelper

/**
 * Permiso de "Alarmas y recordatorios" (`SCHEDULE_EXACT_ALARM`, Android 12+) en Android TV.
 *
 * En móvil lo pide `ReminderReliabilityDialog` (asistente de varios pasos: notificaciones, alarmas
 * exactas, autostart OEM...) enganchado a `MainActivity`; `TvMainActivity` no lo enganchaba, así
 * que en TV nunca se pedía y el permiso quedaba denegado (comprobado en el Google TV Streamer:
 * `SCHEDULE_EXACT_ALARM: granted=false`). Sin él, `ReminderScheduler` se salta la alarma exacta de
 * respaldo (solo queda `setAlarmClock`) y `SportsSyncAlarmScheduler` no programa nada.
 *
 * Ahora se pide junto a "Mostrar sobre otras aplicaciones" en una única pantalla
 * ([TvPermissionsDialog]), que marca el "paso en curso" al abrir Ajustes; aquí queda solo su cierre.
 *
 * Al volver de Ajustes con el permiso concedido, el rearme de alarmas NO depende de esta pantalla:
 * el sistema envía `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` y `ReminderBootReceiver`
 * vuelve a sincronizar recordatorios y la sincronización deportiva.
 */
object TvExactAlarmPrompt {

    /** Al volver a la Activity: cierra el "paso en curso" que se marcó al ir a Ajustes. */
    fun onReturned(activity: Activity) {
        if (ReminderReliabilityHelper.isSetupInProgress(activity)) {
            ReminderReliabilityHelper.clearSetupInProgress(activity)
        }
    }
}
