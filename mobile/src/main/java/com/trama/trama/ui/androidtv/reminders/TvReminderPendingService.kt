package com.trama.trama.ui.androidtv.reminders

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.trama.trama.R
import com.trama.trama.core.util.TramaLog

/**
 * Solo Android TV. Mantiene vivo el proceso mientras un recordatorio espera a que el televisor
 * se encienda (suspensión con "Despertar" desactivado).
 *
 * Sin esto el aviso pendiente solo existía en memoria ([TvReminderPresenter]): la entrega
 * (`ReminderDeliveryService`) termina en segundos, Android congela o mata el proceso con el
 * televisor dormido y, al despertarlo, nadie escuchaba `SCREEN_ON`; el aviso no salía hasta abrir
 * Trama a mano. El propio presentador sigue siendo quien muestra el aviso (con su receptor de
 * `SCREEN_ON`); este servicio solo evita que el proceso desaparezca, y se para solo cuando ya no
 * queda ningún aviso pendiente.
 */
class TvReminderPendingService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var startedAtMs = 0L

    private val checkRunnable = object : Runnable {
        override fun run() {
            val expired = System.currentTimeMillis() - startedAtMs > MAX_LIFETIME_MS
            if (expired || !TvReminderPresenter.hasPending()) {
                TramaLog.d(TAG, "Sin avisos pendientes (o tiempo máximo): el servicio se detiene")
                stopSelf()
                return
            }
            handler.postDelayed(this, CHECK_EVERY_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        val notification = buildNotification(this)
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { TramaLog.w(TAG, "No se pudo pasar a primer plano", it) }.isSuccess
        if (!started) {
            stopSelf()
            return
        }
        startedAtMs = System.currentTimeMillis()
        handler.postDelayed(checkRunnable, CHECK_EVERY_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        handler.removeCallbacks(checkRunnable)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TvReminderPendingSvc"
        private const val CHANNEL_ID = "trama_tv_reminder_pending"
        private const val NOTIFICATION_ID = 9302
        private const val CHECK_EVERY_MS = 30_000L

        /** Tope de seguridad: un aviso no espera más de esto aunque no se pueda calcular su fin. */
        private const val MAX_LIFETIME_MS = 6 * 60 * 60 * 1000L

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TvReminderPendingService::class.java))
            }.onFailure { TramaLog.w(TAG, "No se pudo arrancar el servicio de aviso pendiente", it) }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.tv_wake_watch_channel_name),
                    NotificationManager.IMPORTANCE_MIN
                )
            )
        }

        private fun buildNotification(context: Context): Notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.logo_square)
                .setContentTitle(context.getString(R.string.tv_reminder_pending_notification_title))
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setSilent(true)
                .setOngoing(true)
                .build()
    }
}
