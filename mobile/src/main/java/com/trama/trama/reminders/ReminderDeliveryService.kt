package com.trama.trama.reminders

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.NotificationPermissionHelper
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.model.mylist.TvListEntry
import com.trama.trama.ui.androidtv.reminders.TvReminderAlert
import com.trama.trama.ui.androidtv.reminders.TvReminderPresenter
import com.trama.trama.ui.androidtv.reminders.TvReminderWaker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderDeliveryService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android exige llamar a startForeground() tras startForegroundService() SIEMPRE, también si
        // luego no hay nada que entregar: salir antes con stopSelf() mataba la app entera
        // (ForegroundServiceDidNotStartInTimeException, p. ej. con una alarma disparándose sin permiso
        // de notificaciones concedido o con datos restaurados). Por eso va lo primero.
        if (!startForegroundImmediately()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        fun finishWithoutDelivery(): Int {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (intent?.action != ReminderAlarmContract.ACTION_DELIVER) return finishWithoutDelivery()

        val itemKey = intent.getStringExtra(ReminderAlarmContract.EXTRA_ITEM_KEY).orEmpty()
        val title = intent.getStringExtra(ReminderAlarmContract.EXTRA_TITLE).orEmpty()
        val body = intent.getStringExtra(ReminderAlarmContract.EXTRA_BODY).orEmpty()
        if (itemKey.isBlank() || title.isBlank()) return finishWithoutDelivery()

        if (!ReminderDeliveryGate.shouldDeliver(this, itemKey)) return finishWithoutDelivery()

        // En TV el aviso lo pinta Trama (TvReminderPresenter): no depende de las notificaciones.
        if (!AppLocale.isTelevision(this) && !NotificationPermissionHelper.hasPermission(this)) {
            return finishWithoutDelivery()
        }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                deliverReminder(applicationContext, itemKey, title, body)
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundImmediately(): Boolean {
        ReminderNotificationHelper.ensureChannel(this)
        val notification = ReminderNotificationHelper.buildForegroundNotification(this)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    ReminderAlarmContract.DELIVERY_FOREGROUND_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
                )
            } else {
                startForeground(ReminderAlarmContract.DELIVERY_FOREGROUND_NOTIFICATION_ID, notification)
            }
        }.onFailure { error ->
            TramaLog.w(TAG, "No se pudo iniciar el servicio en primer plano", error)
        }.isSuccess
    }

    companion object {
        private const val TAG = "ReminderDeliveryService"

        /**
         * La entrega en sí. Vive fuera de la instancia del servicio para que, en TV,
         * [ReminderAlarmReceiver] pueda hacerla él mismo si Android no deja arrancar el servicio
         * en primer plano (ver allí).
         */
        internal suspend fun deliverReminder(context: Context, itemKey: String, title: String, body: String) {
            val app = TramaApplication.from(context)
            // Ni quitado, ni ya avisado (salvo que se pospusiera): ver MyListRepository.
            if (!app.container.myListRepository.isReminderPendingDelivery(itemKey)) return
            val isTv = AppLocale.isTelevision(context)
            if (!isTv && !NotificationPermissionHelper.hasPermission(context)) return

            val playbackChannel = app.container.reminderChannelResolver.resolveChannel(itemKey)
            // La entrada de "Mi lista" se lee AHORA, antes de borrarla: de ella salen los datos del
            // aviso de TV y, en los recordatorios deportivos automáticos, el idTopic con el que se
            // marca el evento como "ya avisado" (ver más abajo).
            val reminderEntry = tvReminderEntry(context, itemKey)
            // Solo TV: el recordatorio es la franja Ver / Posponer / Descartar de TvReminderPresenter.
            val tvAlert = if (isTv) {
                TvReminderAlert.from(itemKey, title, body, reminderEntry, playbackChannel)
            } else {
                null
            }

            ReminderNotificationHelper.show(
                context = context,
                itemKey = itemKey,
                title = title,
                body = body,
                playbackChannel = playbackChannel,
                smallIconRes = R.drawable.logo_square,
                fullScreenIntent = tvAlert?.let { tvFullScreenIntent(context, it) }
            )
            tvAlert?.let { TvReminderPresenter.present(context, it) }
            ReminderDeliveryGate.markDelivered(context, itemKey)
            // Ya no se borra: queda en "Mi lista" como avisado (en emisión, con "Ver") hasta que
            // termine el programa, y desde ahí se puede posponer o quitar.
            app.container.myListRepository.markReminderNotified(itemKey)
            app.container.reminderScheduler.cancelByKey(itemKey)

            // Sin esto, FeaturedSportsReminderSynchronizer ve el evento como "sin recordatorio
            // todavía" en cuanto se borra la entrada, y lo vuelve a crear en el próximo sync() con
            // el aviso ya vencido: el scheduler lo dispararía "ahora mismo" y sonaría una segunda
            // vez. BUGFIX (2026-10-04): la clave automática es `REMINDER:SPORTS_AUTO:<eventId>` y de
            // ella sola no sale ningún idTopic, así que la marca nunca se escribía; ahora sale de la
            // entrada leída antes de borrarla y, si el evento no tiene idTopic, se marca por eventId.
            if (SportsReminderSupport.isAutoReminderKey(itemKey)) {
                SportsReminderSupport.autoSuppressionKeyFromReminder(itemKey, reminderEntry)
                    ?.let { key -> app.container.myListRepository.suppressAutoSportsReminder(key) }
            }
        }

        private suspend fun tvReminderEntry(context: Context, itemKey: String): TvListEntry? =
            when (val payload = TramaApplication.from(context).container.myListRepository.getReminderPayload(itemKey)) {
                is ReminderPayload.Tv -> payload.entry
                is ReminderPayload.Sports -> SportsReminderSupport.toTvListEntry(payload.entry)
                null -> null
            }

        /**
         * Segunda vía para que el sistema abra el aviso de TV cuando Trama no está a la vista (ver
         * TvReminderWaker). No se pone con Trama en primer plano (el aviso sale dentro de la app)
         * ni con el televisor en suspensión y "Despertar" desactivado: un fullScreenIntent lo
         * encendería.
         */
        private fun tvFullScreenIntent(context: Context, alert: TvReminderAlert): PendingIntent? {
            if (TvReminderPresenter.hasForegroundHost()) return null
            val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive != false
            val wakeEnabled = TramaApplication.from(context).container.tvDevicePrefs.reminderWakeFromSleep
            if (!interactive && !wakeEnabled) return null
            return TvReminderWaker.fullScreenPendingIntent(context, alert, deviceAsleep = !interactive)
        }
    }
}
