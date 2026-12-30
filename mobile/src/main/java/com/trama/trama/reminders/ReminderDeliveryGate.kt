package com.trama.trama.reminders

import android.content.Context
import androidx.core.content.edit

object ReminderDeliveryGate {

    private const val DEDUPE_WINDOW_MS = 120_000L

    fun shouldDeliver(context: Context, itemKey: String): Boolean {
        val prefs = context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
        val lastDeliveredAt = prefs.getLong(deliveryKey(itemKey), 0L)
        return System.currentTimeMillis() - lastDeliveredAt >= DEDUPE_WINDOW_MS
    }

    fun markDelivered(context: Context, itemKey: String) {
        context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putLong(deliveryKey(itemKey), System.currentTimeMillis())
            }
    }

    /**
     * Reserva la entrega de [itemKey] para quien llama: `true` solo para el PRIMERO que lo pida
     * dentro de [CLAIM_WINDOW_MS]. Hace falta porque la alarma principal (`setAlarmClock`) y la de
     * respaldo (`setExactAndAllowWhileIdle`) saltan en el mismo instante y [shouldDeliver] las
     * dejaba pasar a las dos: [markDelivered] se escribe al TERMINAR la entrega, decenas de
     * milisegundos después. La ventana es corta a propósito: si la entrega reservada muere a
     * medias, un intento posterior no queda bloqueado los 2 minutos de [shouldDeliver].
     */
    @Synchronized
    fun tryClaim(context: Context, itemKey: String): Boolean {
        val prefs = context.getSharedPreferences(ReminderAlarmContract.PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val claimedAt = prefs.getLong(claimKey(itemKey), 0L)
        if (now - claimedAt in 0 until CLAIM_WINDOW_MS) return false
        prefs.edit { putLong(claimKey(itemKey), now) }
        return true
    }

    private const val CLAIM_WINDOW_MS = 15_000L

    private fun deliveryKey(itemKey: String): String = "delivered_at_$itemKey"

    private fun claimKey(itemKey: String): String = "claimed_at_$itemKey"
}
