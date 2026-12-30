package com.trama.trama.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.worker.TvWakeWatchScheduler

/**
 * Servicio en primer plano que mantiene vivo el proceso para enterarse de cuándo el televisor
 * vuelve del modo suspensión (`ACTION_SCREEN_OFF` seguido de `ACTION_SCREEN_ON`; ese broadcast
 * solo se puede recibir en tiempo de ejecución, nunca desde el manifiesto) y abrir Trama entonces.
 *
 * Solo existe mientras la opción General "Abrir tras despertar del modo suspensión" está activa:
 * se arranca al activarla y al encender el televisor ([TvBootReceiver]) y se para al
 * desactivarla. Es la única situación en la que Trama se queda en segundo plano a propósito.
 * Tipo `specialUse` (Android 14): no encaja en ninguno de los tipos con nombre.
 */
class TvWakeWatchService : Service() {

    private var wasAsleep = false
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                // Solo la suspensión real: el salvapantallas NO abre Trama.
                Intent.ACTION_SCREEN_OFF -> wasAsleep = true
                Intent.ACTION_SCREEN_ON -> {
                    // Solo al VOLVER del modo suspensión, no en el primer SCREEN_ON tras arrancar.
                    if (!wasAsleep) return
                    wasAsleep = false
                    if (!prefs().openAfterWake) {
                        stopSelf()
                        return
                    }
                    TramaLog.d(TAG, "Televisor despierto (${intent.action}): se abrirá Trama")
                    TvBackgroundLaunch.launchAfterWake(context)
                }
            }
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
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
        // El servicio puede nacer con el televisor YA dormido (lo levanta el worker de autocuración,
        // o una alarma de recordatorio que arranca el proceso): ese SCREEN_OFF no lo vio nadie, y sin
        // esto el SCREEN_ON siguiente se descartaba como "no venía de una suspensión". Confirmado en
        // el Streamer: servicio arrancado en plena suspensión y, 30 s después, un despertar ignorado.
        wasAsleep = getSystemService(PowerManager::class.java)?.isInteractive == false
        if (wasAsleep) TramaLog.d(TAG, "Servicio arrancado con el televisor en suspensión")
        // Autocuración: si este servicio muere sin que "Abrir tras despertar" se haya
        // desactivado, el worker periódico lo reinicia solo (ver TvWakeWatchScheduler).
        TvWakeWatchScheduler.ensureScheduled(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!prefs().openAfterWake) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun prefs() = TramaApplication.from(this).container.tvDevicePrefs

    companion object {
        private const val TAG = "TvWakeWatchService"
        private const val CHANNEL_ID = "trama_tv_wake_watch"
        private const val NOTIFICATION_ID = 9301

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TvWakeWatchService::class.java))
            }.onFailure { TramaLog.w(TAG, "No se pudo arrancar el servicio", it) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, TvWakeWatchService::class.java)) }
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
                .setContentTitle(context.getString(R.string.tv_wake_watch_notification_title))
                .setContentText(context.getString(R.string.tv_wake_watch_notification_body))
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setSilent(true)
                .setOngoing(true)
                .build()
    }
}
