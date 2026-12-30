package com.trama.trama.ui.androidtv.reminders

import android.content.Intent
import com.trama.trama.data.model.mylist.TvListEntry
import com.trama.trama.reminders.ReminderAlarmContract
import com.trama.trama.reminders.ReminderLaunchActivity
import com.trama.trama.reminders.SportsReminderSupport
import com.trama.trama.ui.player.model.PlayerChannelItem

/**
 * Todo lo que necesita el aviso de recordatorio de Android TV ([TvReminderBannerController]) para
 * pintarse y actuar SIN volver a la base de datos: el recordatorio se borra de "Mi lista" en cuanto
 * se entrega, así que "Posponer" (que vuelve a mostrarlo 5 minutos después) viaja con sus datos
 * dentro del Intent ([writeTo] / [fromIntent]).
 */
data class TvReminderAlert(
    val itemKey: String,
    val title: String,
    /** Texto de la notificación ("Empieza en 2 minutos en La 1"): respaldo si no hay hora de inicio. */
    val body: String,
    val channelName: String,
    val logoUrl: String,
    /** 0 = desconocida. */
    val startTimeMs: Long,
    /** 0 = sin hora de fin fiable (eventos deportivos: su fin es una estimación de 3 horas). */
    val endTimeMs: Long,
    /** Canal a abrir con "Ver"; `null` = no se encontró en las listas del usuario. */
    val channel: PlayerChannelItem?
) {

    /** El programa ya terminó: no tiene sentido mostrar un aviso que quedó pendiente. */
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val limit = when {
            endTimeMs > 0L -> endTimeMs
            startTimeMs > 0L -> startTimeMs + PENDING_GRACE_MS
            else -> return false
        }
        return nowMs >= limit
    }

    fun writeTo(intent: Intent) {
        intent.putExtra(EXTRA_ITEM_KEY, itemKey)
        intent.putExtra(EXTRA_TITLE, title)
        intent.putExtra(EXTRA_BODY, body)
        intent.putExtra(EXTRA_CHANNEL_NAME, channelName)
        intent.putExtra(EXTRA_LOGO_URL, logoUrl)
        intent.putExtra(EXTRA_START, startTimeMs)
        intent.putExtra(EXTRA_END, endTimeMs)
        // Mismos extras que ReminderLaunchActivity, para leerlos con su channelFromIntent().
        channel?.let {
            intent.putExtra(ReminderAlarmContract.EXTRA_STREAM_URL, it.streamUrl)
            intent.putExtra(ReminderAlarmContract.EXTRA_CHANNEL_ID, it.channelId)
            intent.putExtra(ReminderAlarmContract.EXTRA_CHANNEL_TITLE, it.title)
            intent.putExtra(ReminderAlarmContract.EXTRA_PROGRAM_TITLE, it.programTitle)
            intent.putExtra(ReminderAlarmContract.EXTRA_USER_AGENT, it.userAgent)
            intent.putExtra(ReminderAlarmContract.EXTRA_CHANNEL_LOGO_URL, it.logoUrl)
        }
    }

    companion object {
        private const val EXTRA_ITEM_KEY = "tv_reminder_alert_item_key"
        private const val EXTRA_TITLE = "tv_reminder_alert_title"
        private const val EXTRA_BODY = "tv_reminder_alert_body"
        private const val EXTRA_CHANNEL_NAME = "tv_reminder_alert_channel_name"
        private const val EXTRA_LOGO_URL = "tv_reminder_alert_logo_url"
        private const val EXTRA_START = "tv_reminder_alert_start"
        private const val EXTRA_END = "tv_reminder_alert_end"

        /** Sin hora de fin, un aviso pendiente deja de tener interés pasado este margen. */
        private const val PENDING_GRACE_MS = 2 * 60 * 60 * 1000L

        fun fromIntent(intent: Intent): TvReminderAlert? {
            val itemKey = intent.getStringExtra(EXTRA_ITEM_KEY)?.takeIf { it.isNotBlank() } ?: return null
            val title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: return null
            return TvReminderAlert(
                itemKey = itemKey,
                title = title,
                body = intent.getStringExtra(EXTRA_BODY).orEmpty(),
                channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME).orEmpty(),
                logoUrl = intent.getStringExtra(EXTRA_LOGO_URL).orEmpty(),
                startTimeMs = intent.getLongExtra(EXTRA_START, 0L),
                endTimeMs = intent.getLongExtra(EXTRA_END, 0L),
                channel = ReminderLaunchActivity.channelFromIntent(intent)
            )
        }

        /** [entry] = recordatorio tal y como está en "Mi lista" (`null` si ya no se pudo leer). */
        fun from(
            itemKey: String,
            title: String,
            body: String,
            entry: TvListEntry?,
            channel: PlayerChannelItem?
        ): TvReminderAlert {
            val isSports = SportsReminderSupport.isSportsReminderKey(itemKey)
            return TvReminderAlert(
                itemKey = itemKey,
                title = title,
                body = body,
                // Deportes: channelName es la lista de canales del evento ("DAZN 1, M+ LaLiga"); se
                // enseña el canal que realmente abrirá "Ver".
                channelName = channel?.title?.takeIf { it.isNotBlank() } ?: entry?.channelName.orEmpty(),
                // Regla de logos: el del canal de la lista del usuario; el guardado en el
                // recordatorio (en deportes, el escudo del evento) solo como respaldo.
                logoUrl = channel?.logoUrl?.takeIf { it.isNotBlank() } ?: entry?.channelLogoUrl.orEmpty(),
                startTimeMs = entry?.startTime ?: 0L,
                endTimeMs = if (isSports) 0L else entry?.endTime ?: 0L,
                channel = channel
            )
        }
    }
}
