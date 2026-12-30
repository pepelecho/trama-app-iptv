package com.trama.trama.ui.androidtv.reminders

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import com.trama.trama.parental.ParentalControlGate
import com.trama.trama.reminders.ReminderAlarmContract
import com.trama.trama.reminders.ReminderLaunchActivity
import com.trama.trama.tv.TvBackgroundLaunch
import com.trama.trama.ui.common.floating.FloatingCardHost
import com.trama.trama.ui.launch.AppLifecycle
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerActivity
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem
import java.lang.ref.WeakReference
import kotlinx.coroutines.launch

/**
 * Recordatorios en Android TV. En TV las notificaciones del sistema prácticamente no se ven (Google
 * TV solo enseña las de apps del sistema), así que el recordatorio lo muestra Trama: una franja
 * superior con Ver / Posponer / Descartar (`view_tv_reminder_banner`).
 *
 * La franja es un aviso FLOTANTE ([FloatingCardHost]), no de una pantalla concreta:
 *  - Con "Mostrar sobre otras aplicaciones" concedido es una ventana propia de la app: sigue a la
 *    vista al pasar de Inicio al reproductor (p. ej. al abrirse el último canal tras despertar),
 *    a la guía o a un VOD, y también sale sobre el inicio de Google TV u otras apps. No pausa el
 *    canal que haya debajo.
 *  - Sin el permiso, un diálogo sobre la pantalla de Trama a la vista que se muda a la siguiente
 *    pantalla que se ponga delante. Si Trama no está a la vista, espera a que lo esté.
 *
 * Televisor en suspensión (o con el salvapantallas): el aviso espera en la cola ([queue]) y sale en cuanto se
 * enciende la pantalla (o termina el salvapantallas), mientras el programa no haya terminado. Con
 * la opción "Despertar tras el modo de suspensión" (Opciones, Otros) además se enciende el
 * televisor y se pone Trama delante ([TvReminderWaker]). Se espera a la pantalla encendida a
 * propósito: la cuenta atrás de "Ver" no debe correr con el televisor apagado.
 */
object TvReminderPresenter {

    private const val TAG = "TvReminderPresenter"
    private const val CARD_KEY_PREFIX = "tv_reminder:"

    private val mainHandler = Handler(Looper.getMainLooper())
    private var resumedActivity: WeakReference<Activity>? = null

    /**
     * Avisos que esperan su turno, en orden de llegada. Solo hay UNO a la vista ([current]); si
     * salta otro recordatorio mientras tanto (programas o eventos que se solapan) espera aquí y sale
     * en cuanto el usuario resuelve el que tiene delante (Ver, Posponer, Descartar o fin de la
     * cuenta atrás). Antes el nuevo sustituía al anterior: el primero se perdía para siempre y,
     * al compartir los dos la misma ranura, un cierre tardío del primero cerraba también el
     * segundo y sus botones dejaban de responder.
     */
    private val queue = ArrayDeque<TvReminderAlert>()
    private var current: TvReminderAlert? = null

    /** Avisos que llegaron con otro ya a la vista: al salir no cambian de canal solos (ver [ReminderCard]). */
    private val waitedKeys = HashSet<String>()
    private var dreaming = false
    private var appContext: Context? = null

    /** Solo se llama en Android TV (ver `TramaApplication.onCreate`). */
    fun install(application: Application) {
        appContext = application.applicationContext
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumedActivity = WeakReference(activity)
                // Sin ventana propia (falta el permiso) el aviso pendiente necesita una pantalla de
                // Trama a la vista; con ella ya habría salido al encenderse la pantalla.
                if (queue.isNotEmpty() && canHost(activity)) mainHandler.post { showNext("pantalla de Trama a la vista") }
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumedActivity?.get() === activity) resumedActivity = null
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
        ContextCompat.registerReceiver(
            application,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_DREAMING_STARTED -> dreaming = true
                        Intent.ACTION_DREAMING_STOPPED -> {
                            dreaming = false
                            showNext("fin del salvapantallas")
                        }
                        Intent.ACTION_SCREEN_ON -> showNext("pantalla encendida")
                    }
                }
            },
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_DREAMING_STARTED)
                addAction(Intent.ACTION_DREAMING_STOPPED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    /** Hay algún aviso esperando su turno (de un programa que aún no terminó). */
    fun hasPending(): Boolean {
        queue.removeAll { it.isExpired() }
        return queue.isNotEmpty()
    }

    /** `true` = hay una pantalla de Trama a la vista y el aviso saldrá encima de ella. */
    fun hasForegroundHost(): Boolean = resumedActivity?.get()?.let(::canHost) == true

    /** La pantalla de Trama que el usuario tiene delante ahora mismo, si hay alguna. La usa también
     *  el arranque automático (`TvBackgroundLaunch`) para no relanzar encima de lo que ya se ve. */
    fun visibleActivity(): Activity? = resumedActivity?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun present(context: Context, alert: TvReminderAlert) {
        val appContext = context.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { present(appContext, alert) }
            return
        }
        val interactive = appContext.getSystemService(PowerManager::class.java)?.isInteractive != false
        if (!interactive || dreaming) {
            presentWhileAsleep(appContext, alert)
            return
        }
        enqueue(alert)
        showNext("recordatorio")
    }

    private fun presentWhileAsleep(appContext: Context, alert: TvReminderAlert) {
        enqueue(alert)
        if (!TramaApplication.from(appContext).container.tvDevicePrefs.reminderWakeFromSleep) {
            TramaLog.d(TAG, "Televisor en suspensión y \"Despertar\" desactivado: el aviso espera a que se encienda")
            // El proceso no puede morir mientras espera: si no, al encender no hay nadie escuchando.
            TvReminderPendingService.start(appContext)
            return
        }
        // Al encenderse la pantalla (SCREEN_ON / fin del salvapantallas) sale el aviso, que ya
        // flota sobre la pantalla en la que Trama acabe (Inicio o el último canal).
        TramaLog.d(TAG, "Despertar por recordatorio: se enciende el televisor y se pone Trama delante")
        TvReminderWaker.wakeAndOpenTrama(appContext)
    }

    /** A la cola, sin duplicados: el mismo recordatorio (doble entrega, "Posponer") no se repite. */
    private fun enqueue(alert: TvReminderAlert) {
        if (current?.itemKey == alert.itemKey) return
        queue.removeAll { it.itemKey == alert.itemKey }
        queue.addLast(alert)
        if (current != null) waitedKeys += alert.itemKey
    }

    /**
     * Enseña el siguiente aviso de la cola si no hay otro a la vista y hay dónde: ventana propia
     * (con el permiso) o una pantalla de Trama a la vista. Si no, sigue esperando. Los avisos de
     * programas que ya terminaron se descartan por el camino.
     */
    private fun showNext(reason: String) {
        if (current != null) return
        val context = appContext ?: return
        while (queue.firstOrNull()?.isExpired() == true) waitedKeys -= queue.removeFirst().itemKey
        val alert = queue.firstOrNull() ?: return
        val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive != false
        if (!interactive || dreaming) return
        if (!TvBackgroundLaunch.canLaunchFromBackground(context) && !hasForegroundHost()) return
        queue.removeFirst()
        current = alert
        val autoWatch = waitedKeys.remove(alert.itemKey).not()
        TramaLog.d(TAG, "Aviso de recordatorio a la vista ($reason); en espera: ${queue.size}")
        FloatingCardHost.show(ReminderCard(alert, autoWatch))
    }

    /** El aviso a la vista se ha resuelto: le toca al siguiente de la cola. */
    private fun onCardClosed(alert: TvReminderAlert) {
        if (current?.itemKey != alert.itemKey) return
        current = null
        // En la vuelta siguiente: el OK que cerró este aviso no debe caer en el nuevo.
        mainHandler.post { showNext("aviso anterior resuelto") }
    }

    /** [TvReminderAlertActivity] ya lo está enseñando: deja de estar pendiente. */
    fun onShownByAlertActivity(alert: TvReminderAlert) {
        queue.removeAll { it.itemKey == alert.itemKey }
        waitedKeys -= alert.itemKey
    }

    // ------------------------------------------------------------------ acciones (compartidas)

    /**
     * "Ver": abre el canal en directo pasando por el control parental. Si [host] es el propio
     * reproductor se cierra al abrir el nuevo, para no apilar dos reproductores (y dos conexiones
     * al proveedor). [onFinished] llega tanto si se abre como si se cancela el PIN.
     */
    fun watch(host: FragmentActivity, channel: PlayerChannelItem, onFinished: () -> Unit = {}) {
        fun playerIntent() = PlayerIntent.fromChannel(
            context = host,
            channel = channel,
            isLive = true,
            zapScope = ZapChannelScope.ALL_CHANNELS
        )
        if (PlaybackLauncher.shouldUseExternalPlayer(host, isLive = true, channel = channel)) {
            PlaybackLauncher.launchLive(host, channel.streamUrl, channel.title, channel) { playerIntent() }
            onFinished()
            return
        }
        ParentalControlGate.requestChannelAccess(
            activity = host,
            channel = channel,
            onGranted = {
                val intent = playerIntent()
                // Aviso enseñado sobre otra app: `host` es TvReminderAlertActivity, que vive en su
                // PROPIA tarea. Abrir el reproductor desde ella lo metía en esa tarea y dejaba dos
                // tareas de Trama (la principal, con lo que tuviera, seguía debajo). Se abre desde
                // la pantalla de arriba de la tarea principal: cae en ella y la trae al frente. Si
                // Trama no tiene tarea abierta, no hay nada que duplicar y se abre desde el aviso.
                val launcher = if (host is TvReminderAlertActivity) AppLifecycle.topMainTaskScreen() ?: host else host
                (launcher as? PlayerActivity)?.finish()
                launcher.startActivity(intent)
                onFinished()
            },
            onDenied = { onFinished() }
        )
    }

    /**
     * "Posponer": el recordatorio sigue en "Mi lista" como pospuesto (se ve allí y se puede
     * cancelar) y vuelve a avisar dentro de [TvReminderSnooze.SNOOZE_MS] por la alarma de siempre,
     * que sobrevive a un reinicio. Si la entrada ya no existe (se quitó entretanto), queda la vía
     * antigua: una alarma suelta con el aviso dentro.
     */
    fun snooze(context: Context, alert: TvReminderAlert) {
        val appContext = context.applicationContext
        clearNotification(appContext, alert.itemKey)
        val container = TramaApplication.from(appContext).container
        container.applicationScope.launch {
            val untilMs = System.currentTimeMillis() + TvReminderSnooze.SNOOZE_MS
            val persisted = runCatching { container.myListRepository.snoozeReminder(alert.itemKey, untilMs) }
                .getOrDefault(false)
            if (!persisted) {
                mainHandler.post { TvReminderSnooze.schedule(appContext, alert) }
                return@launch
            }
            runCatching { container.reminderScheduler.syncWithDatabase() }
                .onFailure { TramaLog.w(TAG, "No se pudo programar el aviso pospuesto", it) }
            mainHandler.post { TvReminderSnooze.scheduleInProcessDelivery(appContext, alert, untilMs) }
        }
    }

    /** "Cancelar posponer" desde "Mi lista": no habrá otro aviso; sigue en la lista como avisado. */
    suspend fun cancelSnooze(context: Context, itemKey: String): Boolean {
        val appContext = context.applicationContext
        val container = TramaApplication.from(appContext).container
        val cancelled = container.myListRepository.cancelReminderSnooze(itemKey)
        container.reminderScheduler.cancelByKey(itemKey)
        mainHandler.post { TvReminderSnooze.cancel(appContext, itemKey) }
        return cancelled
    }

    /** La notificación del sistema que acompaña al aviso (por si el dispositivo sí la enseña). */
    fun clearNotification(context: Context, itemKey: String) {
        NotificationManagerCompat.from(context.applicationContext)
            .cancel(ReminderAlarmContract.NOTIFICATION_TAG, itemKey.hashCode())
    }

    private fun canHost(activity: Activity): Boolean =
        activity is FragmentActivity &&
            activity !is TvReminderAlertActivity &&
            activity !is TvReminderWakeActivity &&
            activity !is ReminderLaunchActivity &&
            !activity.isFinishing &&
            !activity.isDestroyed

    // ------------------------------------------------------------------ aviso flotante

    /**
     * La franja como aviso flotante. Se vuelve a pintar en cada mudanza de pantalla (modo diálogo),
     * así que la cuenta atrás se guarda aquí ([countdownEndsAtUptimeMs]) y no vuelve a empezar.
     * Clave propia por recordatorio: cerrar uno nunca puede cerrar otro.
     */
    private class ReminderCard(
        private val alert: TvReminderAlert,
        private val autoWatchOnTimeout: Boolean
    ) :
        FloatingCardHost.Card(CARD_KEY_PREFIX + alert.itemKey) {

        override val layoutRes: Int = R.layout.view_tv_reminder_banner

        override val gravity: Int = Gravity.TOP

        private var countdownEndsAtUptimeMs: Long? = null

        override fun bind(view: View, close: () -> Unit): FloatingCardHost.Binding {
            val context = view.context.applicationContext
            // Cerrar del todo = retirarlo y dar paso al siguiente de la cola.
            val finish = {
                close()
                onCardClosed(alert)
            }
            if (alert.isExpired()) {
                view.post(finish)
                return object : FloatingCardHost.Binding {
                    override fun stop() = Unit
                    override fun onBack() = finish()
                }
            }
            val controller = TvReminderBannerController(
                root = view,
                alert = alert,
                onWatch = {
                    finish()
                    clearNotification(context, alert.itemKey)
                    alert.channel?.let { channel -> watchFromCard(context, channel) }
                },
                onLater = {
                    finish()
                    snooze(context, alert)
                },
                onDismiss = {
                    finish()
                    clearNotification(context, alert.itemKey)
                },
                countdownEndsAtUptimeMs = countdownEndsAtUptimeMs,
                queuedCount = { queue.size },
                autoWatchOnTimeout = autoWatchOnTimeout
            )
            countdownEndsAtUptimeMs = controller.countdownEndsAtUptimeMs
            controller.start()
            return object : FloatingCardHost.Binding {
                override fun stop() = controller.stop()
                override fun onBack() = controller.dismissFromBack()
            }
        }

        /**
         * "Ver" desde el aviso flotante: con Trama a la vista, el canal se abre desde esa pantalla;
         * con otra app delante, desde una ventana invisible de Trama que hace de anfitriona del
         * posible PIN parental ([TvReminderAlertActivity.createWatchIntent]).
         */
        private fun watchFromCard(context: Context, channel: PlayerChannelItem) {
            val host = resumedActivity?.get()?.takeIf { canHost(it) && AppLifecycle.isMainTaskScreen(it) } as? FragmentActivity
            if (host != null) {
                watch(host, channel)
                return
            }
            runCatching {
                context.startActivity(TvReminderAlertActivity.createWatchIntent(context, alert))
            }.onFailure { TramaLog.w(TAG, "No se pudo abrir el canal del recordatorio", it) }
        }
    }
}
