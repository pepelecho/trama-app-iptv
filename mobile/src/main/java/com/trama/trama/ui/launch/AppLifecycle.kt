package com.trama.trama.ui.launch

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.trama.trama.MainActivity
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import com.trama.trama.reminders.ReminderLaunchActivity
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.reminders.TvReminderAlertActivity
import com.trama.trama.ui.androidtv.reminders.TvReminderWakeActivity
import com.trama.trama.parental.ParentalControlSession
import com.trama.trama.ui.player.PlayerActivity
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.VodPlayerActivity
import com.trama.trama.ui.player.VodPlayerIntent
import com.trama.trama.ui.player.model.PlayerChannelItem
import com.trama.trama.ui.player.sleep.AppSleepTimer

/**
 * Ciclo de vida de la aplicación: qué pasa al salir con HOME, al entrar el televisor en suspensión,
 * al volver y al recrear Android el proceso. Todo el registro de Logcat va con la etiqueta
 * `Trama:Lifecycle`.
 *
 * Cada situación conserva su significado (en móvil solo aplican HOME y el registro: apagar la
 * pantalla del teléfono no es una "suspensión"):
 *  1. HOME: no se toca NADA. La tarea pasa a segundo plano y vuelve tal cual, en la misma
 *     instancia. Lo único que caduca, y solo tras [LifecycleTimings.HOME_PIN_TIMEOUT_MS] en
 *     segundo plano, es la autorización temporal del PIN parental.
 *  2. Suspensión del televisor (`SCREEN_OFF`; el salvapantallas NO cuenta): al
 *     empezar solo se apunta CUÁNDO (persistente) y caduca el PIN parental; no se decide nada ni se
 *     cierra nada. Al volver, SIEMPRE (sin margen de gracia) es una entrada limpia, con Inicio de base y
 *     prioridad VOD en curso > último canal (si está activado; si el reproductor que había es ese
 *     canal, se conserva) > Inicio. "Abrir tras despertar" solo decide si Trama se pone delante
 *     sola (`TvBackgroundLaunch`), no qué se ve.
 *  3. Arranque por encendido / 4. lanzamiento desde el launcher sin tarea: arranque limpio de la
 *     raíz ([onRootFreshStart]); con tarea, el launcher la trae tal cual (= vuelta de HOME).
 *  5. BACK hasta salir: salida real; la siguiente apertura es un arranque limpio.
 *  6. Proceso destruido en segundo plano: Android recrea la pantalla que había; se respeta salvo
 *     que una suspensión por medio diga Inicio, en cuyo caso esa pantalla se descarta.
 *
 * "Volver a Inicio" se hace SIEMPRE dentro de la tarea e instancia que ya existen: se terminan las
 * pantallas que hay sobre la Activity raíz y se le pide a esta que muestre Inicio. Nunca se lanza
 * otra Activity raíz ni se usa `CLEAR_TOP`. Traer Trama al frente es [bringToFront]
 * (`AppTask.moveToFront`, sin intent: no puede crear instancias).
 *
 * Falso positivo de lint (`StaticFieldLeak`): [alive], [resumed], [openedAfterSuspend] y
 * [appContext] son referencias de proceso a propósito (este objeto ES el rastreador global del
 * ciclo de vida), pero cada Activity se quita en `onActivityDestroyed`/`onActivityPaused` — nunca
 * sobreviven a su Activity. [appContext] es el `applicationContext`, no una Activity.
 */
@SuppressLint("StaticFieldLeak")
object AppLifecycle {

    private const val TAG = "Lifecycle"

    /** Activities vivas, en orden de creación (la raíz primero). Solo hilo principal. */
    private val alive = ArrayList<Activity>()

    /**
     * Pantallas abiertas A PROPÓSITO con una vuelta a Inicio todavía apuntada (p. ej. "Ver" en un
     * aviso de recordatorio tras una suspensión): la vuelta a Inicio cierra lo que había antes de
     * dormir, no lo que el usuario acaba de pedir.
     */
    private val openedAfterSuspend = ArrayList<Activity>()
    private var startedCount = 0
    private var resumed: Activity? = null
    private var television = false
    private var appContext: Context? = null

    /** Entrada limpia pendiente de aplicar "abrir el último canal" en cuanto Inicio esté a la vista. */
    private var autoLaunchPending = false

    /** `elapsedRealtime` del último paso a segundo plano (0 = Trama a la vista o nunca abierta). */
    private var backgroundedAtElapsedMs = 0L

    /** Canal protegido que había en pantalla al suspender: pendiente de abrir el siguiente sin PIN. */
    private var protectedSkipFrom: PlayerChannelItem? = null

    /** Este proceso vio el `SCREEN_OFF` de la suspensión en curso (si no, se la perdió). */
    private var screenOffSeen = false

    fun install(application: Application, television: Boolean) {
        this.television = television
        appContext = application.applicationContext
        application.registerActivityLifecycleCallbacks(callbacks)
        if (!television) return
        ContextCompat.registerReceiver(
            application,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_SCREEN_OFF -> onScreenOff(context)
                        Intent.ACTION_SCREEN_ON -> onScreenOn()
                    }
                }
            },
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    // ------------------------------------------------------------------ suspensión e Inicio

    /** Persistente: sobrevive a que Android destruya el proceso durante la suspensión. */
    private var pendingHome: Boolean
        get() = prefs()?.pendingHomeAfterSuspend == true
        set(value) {
            val prefs = prefs() ?: return
            if (prefs.pendingHomeAfterSuspend != value) prefs.pendingHomeAfterSuspend = value
        }

    private fun prefs() = appContext?.let { TramaApplication.from(it).container.tvDevicePrefs }

    /**
     * El televisor entra en suspensión. NO se decide ni se cierra nada: se apunta cuándo (solo la
     * primera vez desde que Trama estuvo a la vista: varias suspensiones seguidas sin abrir Trama
     * cuentan desde la primera) y caduca el PIN parental. Reproducción, último canal y posiciones
     * no se tocan.
     */
    private fun onScreenOff(context: Context) {
        // Con el proceso congelado en segundo plano el aviso puede llegar tarde, ya con el
        // televisor otra vez encendido: ver onSuspensionNoticedLate.
        val late = context.getSystemService(PowerManager::class.java)?.isInteractive == true
        if (late) {
            onSuspensionNoticedLate("SCREEN_OFF recibido con el televisor ya encendido")
            return
        }
        screenOffSeen = true
        onSuspensionStarted("SCREEN_OFF")
    }

    /**
     * Empieza una suspensión real (pantalla apagada; el salvapantallas no cuenta). Se
     * apunta cuándo, caduca el PIN y se para el temporizador de autoapagado; nada más.
     */
    private fun onSuspensionStarted(source: String) {
        AppSleepTimer.onDeviceSuspended()
        expireParentalPin("suspensión del televisor ($source)")
        leaveProtectedChannelOnSuspend()
        if (!hasMainTask()) {
            TramaLog.d(TAG, "SUSPENSIÓN detectada ($source) sin tarea de Trama abierta: nada que apuntar")
            return
        }
        val prefs = prefs() ?: return
        if (prefs.suspendedAtElapsedMs == 0L) prefs.suspendedAtElapsedMs = SystemClock.elapsedRealtime()
        TramaLog.d(
            TAG,
            "SUSPENSIÓN detectada ($source): se apunta la hora y se conserva todo; se decidirá al volver. " +
                "pantallas=${describeAlive()}"
        )
    }

    private fun onScreenOn() {
        val missed = !screenOffSeen
        screenOffSeen = false
        TramaLog.d(TAG, "SCREEN_ON: el televisor despierta" + if (missed) " (este proceso no vio el SCREEN_OFF)" else "")
        if (missed) onSuspensionNoticedLate("SCREEN_ON sin haber visto el SCREEN_OFF")
    }

    /**
     * Hubo una suspensión y este proceso se entera tarde (estaba congelado en segundo plano, o
     * nació con el televisor ya dormido). No se sabe cuándo empezó: se cuenta desde que Trama
     * pasó a segundo plano, que es lo último que sí se sabe. Si Trama ya está otra vez a la vista,
     * la decisión se toma ahora mismo en vez de dejarla para una vuelta posterior, que sería ya
     * una vuelta normal de HOME.
     */
    private fun onSuspensionNoticedLate(how: String) {
        AppSleepTimer.onDeviceSuspended()
        expireParentalPin("suspensión del televisor (aviso tardío)")
        leaveProtectedChannelOnSuspend()
        val prefs = prefs() ?: return
        if (!hasMainTask()) return
        if (prefs.suspendedAtElapsedMs == 0L) {
            prefs.suspendedAtElapsedMs = prefs.backgroundedAtElapsedMs.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        }
        TramaLog.d(TAG, "SUSPENSIÓN detectada con retraso ($how): se cuenta desde el último paso a segundo plano")
        if (startedCount > 0) {
            resolveSuspension(topMainTaskScreen())
            if (pendingHome) applyHome("suspensión detectada con retraso")
            // Inicio ya estaba a la vista: no habrá un onResume que recoja la petición.
            (resumed as? TvMainActivity)?.onAutoLaunchRequested()
        }
    }

    /**
     * Trama vuelve a verse (o Android recrea su pantalla) con una suspensión apuntada: AQUÍ se
     * decide. Corta = no se toca nada. Larga = entrada limpia: Inicio de base y, por prioridad,
     * el VOD que se estaba viendo (se conserva su pantalla, con su episodio y posición) > el
     * último canal si está activado (lo abre la raíz cuando Inicio esté a la vista) > Inicio.
     * [top] es la pantalla de arriba de la tarea principal en ese momento.
     */
    private fun resolveSuspension(top: Activity?) {
        val prefs = prefs() ?: return
        val since = prefs.suspendedAtElapsedMs
        if (!television || since == 0L) return
        prefs.suspendedAtElapsedMs = 0L
        // Persistente, como la propia suspensión: el proceso puede haber muerto mientras dormía.
        val noAutoLaunch = prefs.noAutoLaunchAfterSuspend
        if (noAutoLaunch) prefs.noAutoLaunchAfterSuspend = false
        // Negativo = el dispositivo se reinició por medio (elapsedRealtime empieza de cero).
        val elapsedS = (SystemClock.elapsedRealtime() - since).coerceAtLeast(0L) / 1000
        // Sin margen de gracia: TODA suspensión es una entrada limpia.
        pendingHome = true
        if (top is VodPlayerActivity && !top.isFinishing) {
            if (top !in openedAfterSuspend) openedAfterSuspend.add(top)
            TramaLog.d(TAG, "DECISIÓN: suspensión de ${elapsedS}s: entrada limpia; hay un VOD en curso -> se recupera ${describe(top)} sobre Inicio (no se abre el último canal)")
        } else if (noAutoLaunch) {
            TramaLog.d(TAG, "DECISIÓN: suspensión de ${elapsedS}s: entrada limpia -> Inicio, sin abrir ningún canal (se cerró un canal protegido con \"abrir el último canal\" desactivada)")
        } else if (top is PlayerActivity && !top.isFinishing && autoPlayEnabled()) {
            // El reproductor en directo que había ES el último canal (se guarda en cada zapeo): se
            // conserva, y él mismo se vuelve a conectar al arrancar, en vez de cerrarlo y abrir el
            // mismo canal desde cero. Los canales protegidos ya se cerraron al suspender.
            if (top !in openedAfterSuspend) openedAfterSuspend.add(top)
            TramaLog.d(TAG, "DECISIÓN: suspensión de ${elapsedS}s: entrada limpia; se conserva el reproductor del último canal ${describe(top)} sobre Inicio")
        } else {
            autoLaunchPending = true
            TramaLog.d(TAG, "DECISIÓN: suspensión de ${elapsedS}s: entrada limpia sin VOD en curso -> Inicio y, si está activado, el último canal")
        }
    }

    /**
     * Consecuencia directa de detectar la suspensión, sin esperar a ningún margen: si el
     * reproductor en directo tiene un canal protegido en pantalla se cierra ahora mismo, y queda
     * pendiente que la raíz abra el siguiente canal sin PIN con la función de siempre
     * (`LastChannelLauncher.launchNextAfterProtected`: catálogo completo, recorrido cíclico,
     * reproductor nuevo). Es la cadena que antes disparaba el despertar con `CLEAR_TOP`. Solo
     * suspensión real; HOME nunca pasa por aquí.
     */
    private fun leaveProtectedChannelOnSuspend() {
        val player = alive.lastOrNull { it is PlayerActivity && !it.isFinishing && !it.isDestroyed } as? PlayerActivity
        val protectedChannel = player?.onDeviceSuspended() ?: return
        // La guía TV no debe quedarse señalando el canal protegido que se estaba viendo (en los dos
        // casos de abajo). Solo aquí: canal protegido en reproducción + suspensión real.
        (alive.lastOrNull { it is TvMainActivity && !it.isFinishing && !it.isDestroyed } as? TvMainActivity)
            ?.resetGuidePositionFromLifecycle()
        // El salto automático al siguiente canal es reproducción automática, y la gobierna la opción
        // General "Abrir el último canal reproducido al abrir la app" (AppConfig.lastChannelOnStart;
        // NO "Abrir tras despertar", que solo decide si Trama se pone delante sola). Con ella
        // DESACTIVADA no se busca ni se abre ningún canal: el reproductor del canal protegido se
        // cierra, queda Inicio, y al despertar Trama sigue en Inicio sin abrir nada por su cuenta.
        // La caducidad del PIN es independiente y ya se ha aplicado.
        if (!autoPlayEnabled()) {
            prefs()?.noAutoLaunchAfterSuspend = true
            // Nada que hubiera quedado pendiente de antes (p. ej. un salto armado con la opción
            // activada que no llegó a abrirse) puede abrir un canal ahora.
            protectedSkipFrom = null
            autoLaunchPending = false
            TramaLog.d(TAG, "SUSPENSIÓN con canal protegido \"${protectedChannel.title}\" y \"abrir el último canal\" DESACTIVADA: reproductor cerrado, Inicio, sin cambio de canal")
            applyHome("suspensión con canal protegido y \"abrir el último canal\" desactivada")
            return
        }
        prefs()?.let { if (it.noAutoLaunchAfterSuspend) it.noAutoLaunchAfterSuspend = false }
        protectedSkipFrom = protectedChannel
        TramaLog.d(TAG, "SUSPENSIÓN con canal protegido \"${protectedChannel.title}\": reproductor cerrado; la raíz abrirá el siguiente canal sin protección")
    }

    /** La raíz, a la vista, recoge el canal protegido del que hay que saltar (ver arriba). */
    fun consumeProtectedSkip(): PlayerChannelItem? {
        val channel = protectedSkipFrom ?: return null
        protectedSkipFrom = null
        // La opción se comprueba también al abrir, no solo al suspender: si entre medias se ha
        // desactivado "Abrir el último canal", el salto pendiente ya no vale.
        if (!autoPlayEnabled()) {
            TramaLog.d(TAG, "Salto de canal protegido descartado: \"abrir el último canal\" está desactivada")
            return null
        }
        return channel
    }

    /** Opción General "Abrir el último canal reproducido al abrir la app" (la reproducción automática). */
    private fun autoPlayEnabled(): Boolean =
        appContext?.let { TramaApplication.from(it).container.configRepository.configState.value.lastChannelOnStart } == true

    /** La raíz dejó de estar a la vista antes de llegar a abrir el canal: sigue pendiente. */
    fun rearmProtectedSkip(channel: PlayerChannelItem) {
        protectedSkipFrom = channel
    }

    /** Solo la AUTORIZACIÓN temporal del PIN; nunca el estado de reproducción. */
    private fun expireParentalPin(reason: String) {
        ParentalControlSession.reset()
        TramaLog.d(TAG, "PIN parental: autorización temporal caducada ($reason)")
    }

    /**
     * Deja Inicio preparado en la instancia existente. Si la Activity raíz no está viva (Android
     * la destruyó; la recreará al volver) queda apuntado y lo consume ella al recrearse.
     */
    private fun applyHome(reason: String) {
        val screens = alive.filter {
            isMainTaskScreen(it) && !isRoot(it) && !it.isFinishing && !it.isDestroyed && it !in openedAfterSuspend
        }
        screens.asReversed().forEach { screen ->
            TramaLog.d(TAG, "DECISIÓN volver a Inicio ($reason): se cierra ${describe(screen)}")
            screen.finish()
        }
        val root = alive.lastOrNull { it is TvMainActivity && !it.isFinishing && !it.isDestroyed } as? TvMainActivity
        val shown = root?.showHomeFromLifecycle() == true
        // Con la raíz parada su estado ya está guardado con la sección ANTERIOR: si Android
        // destruyera ahora el proceso, la recrearía en esa sección. Sigue apuntado hasta que la
        // raíz vuelva a arrancar (ahí se reaplica, ya sin coste, y se da por hecho).
        val durable = shown && root?.supportFragmentManager?.isStateSaved == false
        pendingHome = !durable
        TramaLog.d(
            TAG,
            when {
                durable -> "DECISIÓN volver a Inicio ($reason): Inicio preparado en ${describe(root)} (misma instancia)"
                shown -> "DECISIÓN volver a Inicio ($reason): Inicio preparado en ${describe(root)} (misma instancia, en segundo plano)"
                else -> "DECISIÓN volver a Inicio ($reason): la raíz no está lista; lo aplicará al crearse/recrearse"
            }
        )
    }

    /** La raíz se recrea (o termina de montarse) con una vuelta a Inicio apuntada: la consume. */
    fun consumePendingHomeForRoot(): Boolean {
        if (!television || !pendingHome) return false
        pendingHome = false
        TramaLog.d(TAG, "DECISIÓN: la raíz arranca en Inicio por una suspensión anterior (no se restaura la sección)")
        return true
    }

    /** Arranque limpio de la raíz: ya es Inicio y ya aplica "último canal" por su cuenta. */
    fun onRootFreshStart() {
        if (television) {
            pendingHome = false
            prefs()?.let { if (it.suspendedAtElapsedMs != 0L) it.suspendedAtElapsedMs = 0L }
        }
        autoLaunchPending = false
        protectedSkipFrom = null
        if (television) prefs()?.let { if (it.noAutoLaunchAfterSuspend) it.noAutoLaunchAfterSuspend = false }
    }

    // ------------------------------------------------------------------ "último canal" en una entrada limpia

    /**
     * La raíz, con Inicio a la vista, pregunta si una entrada limpia tras una suspensión
     * dejó pendiente aplicar "abrir el último canal" (que esté activado lo decide
     * `LastChannelLauncher`). Nunca lo deja pendiente una vuelta de HOME.
     */
    fun consumeAutoLaunch(): Boolean {
        if (!autoLaunchPending) return false
        autoLaunchPending = false
        // Ya hay un reproductor abierto (directo o VOD), o se está abriendo: no se apila otro.
        if (hasActivePlayer()) {
            TramaLog.d(TAG, "\"Último canal\" no se abre: ya hay un reproductor abierto")
            return false
        }
        return true
    }

    /** La raíz dejó de estar a la vista antes de llegar a abrir el canal: sigue pendiente. */
    fun rearmAutoLaunch() {
        autoLaunchPending = true
    }

    // ------------------------------------------------------------------ traer al frente

    /**
     * Pone delante la tarea de Trama que ya existe, tal cual esté. Sin intent: no puede crear
     * ninguna Activity. Devuelve `false` si no hay tarea (hace falta un arranque de verdad).
     */
    fun bringToFront(context: Context, reason: String): Boolean {
        val task = mainTask(context) ?: return false
        return runCatching { task.moveToFront() }
            .onSuccess { TramaLog.d(TAG, "Tarea existente traída al frente ($reason), sin crear Activities") }
            .onFailure { TramaLog.w(TAG, "No se pudo traer la tarea al frente ($reason)", it) }
            .isSuccess
    }

    private fun hasMainTask(): Boolean =
        alive.any { isMainTaskScreen(it) } || appContext?.let { mainTask(it) } != null

    private fun mainTask(context: Context): ActivityManager.AppTask? = runCatching {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return@runCatching null
        manager.appTasks.firstOrNull { task ->
            val base = task.taskInfo.baseIntent.component?.className
            base != TvReminderAlertActivity::class.java.name && base != TvReminderWakeActivity::class.java.name
        }
    }.getOrNull()

    /** Hay una pantalla de Trama a la vista ahora mismo (reanudada). */
    fun hasVisibleScreen(): Boolean = resumed?.let { !it.isFinishing && !it.isDestroyed } == true

    /**
     * Otra Activity raíz de la misma clase viva (en CUALQUIER tarea) aparte de [activity]: si
     * existe, [activity] es una segunda Trama y no debe montarse (ver TvMainActivity.onCreate).
     */
    fun otherLiveRoot(activity: Activity): Activity? =
        alive.firstOrNull {
            it !== activity && it.javaClass == activity.javaClass && isRoot(it) && !it.isFinishing && !it.isDestroyed
        }

    /** `elapsedRealtime` de la última salida real de Trama (BACK hasta salir, cerrar la raíz). */
    @Volatile
    var lastUserExitElapsedMs = 0L
        private set

    /** El usuario sale de Trama de verdad (ver TvMainActivity, onExit). */
    fun markUserExit() {
        lastUserExitElapsedMs = SystemClock.elapsedRealtime()
        TramaLog.d(TAG, "SALIDA REAL pedida por el usuario")
    }

    /** Hay un reproductor (directo o VOD) abierto: no se abre otro automáticamente encima. */
    fun hasActivePlayer(): Boolean =
        alive.any { isPlayer(it) && !it.isFinishing && !it.isDestroyed } ||
            SystemClock.elapsedRealtime() < playerLaunchPendingUntilElapsedMs

    // ------------------------------------------------------------------ reproductor único

    /** Directo y VOD son, para el ciclo de vida, EL reproductor: dos interfaces, un solo hueco. */
    private fun isPlayer(activity: Activity) = activity is PlayerActivity || activity is VodPlayerActivity

    /** Hasta cuándo se da por "abriéndose" un reproductor lanzado automáticamente (0 = ninguno). */
    private var playerLaunchPendingUntilElapsedMs = 0L

    /**
     * Una apertura automática ("último canal/contenido") acaba de lanzar un reproductor. Entre el
     * `startActivity` y su `onCreate` todavía no figura como abierto, y otra petición que llegara
     * en ese hueco (despertar, arranque, Inicio que se reanuda) abría un segundo reproductor
     * encima. Queda apuntado hasta que el reproductor se crea, o [PLAYER_LAUNCH_PENDING_MS] si no
     * llega a crearse (reproductor externo, apertura fallida).
     */
    fun markPlayerLaunching() {
        playerLaunchPendingUntilElapsedMs = SystemClock.elapsedRealtime() + PLAYER_LAUNCH_PENDING_MS
    }

    private const val PLAYER_LAUNCH_PENDING_MS = 5_000L

    /**
     * Nunca hay dos reproductores a la vez, sean del tipo que sean: al crearse uno, cualquier otro
     * que siguiera vivo en la tarea (un canal bajo una película, o al revés) se cierra. El que se
     * cierra guarda su progreso como siempre, pero ya no es "lo último que se estaba viendo".
     */
    private fun closeOtherPlayers(newPlayer: Activity) {
        playerLaunchPendingUntilElapsedMs = 0L
        alive.filter {
            it !== newPlayer && isPlayer(it) && it.taskId == newPlayer.taskId && !it.isFinishing && !it.isDestroyed
        }.forEach { old ->
            TramaLog.w(TAG, "Reproductor único: se abre ${describe(newPlayer)} y se cierra ${describe(old)}, que seguía debajo")
            (old as? PlayerActivity)?.onSupersededByPlayer()
            (old as? VodPlayerActivity)?.onSupersededByPlayer()
            old.finish()
        }
    }

    /** Pone delante la tarea de [activity] (la Trama que ya existía), sin crear nada. */
    fun bringTaskOf(activity: Activity, reason: String) {
        val context = appContext ?: return
        runCatching {
            context.getSystemService(ActivityManager::class.java)?.appTasks
                ?.firstOrNull { task ->
                    val info = task.taskInfo
                    @Suppress("DEPRECATION")
                    val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.taskId else info.id
                    id == activity.taskId
                }
                ?.moveToFront()
        }.onSuccess { TramaLog.d(TAG, "Tarea ${activity.taskId} traída al frente ($reason)") }
            .onFailure { TramaLog.w(TAG, "No se pudo traer la tarea ${activity.taskId} al frente ($reason)", it) }
    }

    /** Lo mismo, pero solo pantallas de la tarea principal (no las ventanas de aviso). */
    fun isMainTaskVisible(): Boolean = resumed?.let { isMainTaskScreen(it) && !it.isFinishing && !it.isDestroyed } == true

    /**
     * Cierra Trama entera (todas las pantallas de la tarea principal, de arriba abajo) sin matar el
     * proceso: lo usa el temporizador de autoapagado desde cualquier pantalla, no solo el reproductor.
     */
    fun closeAllScreens(reason: String) {
        val screens = alive.filter { isMainTaskScreen(it) && !it.isFinishing && !it.isDestroyed }
        TramaLog.d(TAG, "CIERRE de Trama ($reason): ${describeAlive()}")
        screens.asReversed().forEach { it.finish() }
    }

    /** La pantalla de más arriba de la tarea principal que sigue viva (aunque no se vea). */
    fun topMainTaskScreen(): Activity? =
        alive.lastOrNull { isMainTaskScreen(it) && !it.isFinishing && !it.isDestroyed }

    // ------------------------------------------------------------------ vuelta a primer plano

    /**
     * Trama vuelve a verse tras estar en segundo plano (HOME, otra app o suspensión). Se distingue
     * por lo que pasó mientras tanto, no por el callback: sin suspensión apuntada es una vuelta de
     * HOME (no se toca nada); con ella, decide [resolveSuspension].
     */
    private fun onReturnToForeground() {
        val since = backgroundedAtElapsedMs
        backgroundedAtElapsedMs = 0L
        if (since == 0L) return // primer arranque de este proceso: no viene de segundo plano
        val awayMs = SystemClock.elapsedRealtime() - since
        val suspended = television && (prefs()?.suspendedAtElapsedMs ?: 0L) != 0L
        TramaLog.d(
            TAG,
            "VUELTA tras ${awayMs / 1000}s en segundo plano: " +
                if (suspended) "hubo una SUSPENSIÓN del televisor por medio" else "vuelta de HOME/otra app, sin suspensión"
        )
        // HOME prolongado: caduca solo la autorización del PIN (la suspensión ya la caducó al apagar).
        if (awayMs >= LifecycleTimings.HOME_PIN_TIMEOUT_MS) {
            expireParentalPin("${awayMs / 60_000} min en segundo plano")
        }
        if (suspended) resolveSuspension(topMainTaskScreen())
    }

    // ------------------------------------------------------------------ reproductores duplicados

    /**
     * Doble OK, dos eventos a la vez...: se acaba de crear un reproductor para el MISMO contenido
     * que otro que ya está abierto (misma clase, misma tarea, misma URL en su Intent, y que no se
     * está cerrando). El recién creado se descarta antes de montar nada (sale de su `onCreate` al
     * verse terminando: ni motor ni conexión). Un reproductor para OTRO contenido no se toca
     * nunca, y uno que se está cerrando para dejar paso al nuevo (recordatorio "Ver") no cuenta.
     */
    private fun discardIfDuplicatePlayer(activity: Activity): Boolean {
        val key = playerContentKey(activity) ?: return false
        val twin = alive.firstOrNull {
            it !== activity && it.javaClass == activity.javaClass && it.taskId == activity.taskId &&
                !it.isFinishing && !it.isDestroyed && playerContentKey(it) == key
        } ?: return false
        TramaLog.w(TAG, "Reproductor DUPLICADO descartado: ${describe(activity)} repite el contenido de ${describe(twin)}")
        activity.finish()
        return true
    }

    private fun playerContentKey(activity: Activity): String? = when (activity) {
        is PlayerActivity -> activity.intent?.getStringExtra(PlayerIntent.EXTRA_VIDEO_URL)
        is VodPlayerActivity -> activity.intent?.getStringExtra(VodPlayerIntent.EXTRA_VIDEO_URL)
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }

    // ------------------------------------------------------------------ registro

    private fun isRoot(activity: Activity) = activity is TvMainActivity || activity is MainActivity

    /** Todo menos las ventanas de aviso, que viven en su propia tarea o son de paso. */
    fun isMainTaskScreen(activity: Activity) =
        activity !is TvReminderAlertActivity && activity !is TvReminderWakeActivity && activity !is ReminderLaunchActivity

    private fun describe(activity: Activity?): String =
        if (activity == null) "null"
        else "${activity.javaClass.simpleName}@${Integer.toHexString(System.identityHashCode(activity))}[tarea ${activity.taskId}]"

    private fun describeAlive(): String = alive.joinToString(prefix = "[", postfix = "]") { describe(it) }

    private val callbacks = object : Application.ActivityLifecycleCallbacks {

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            alive.add(activity)
            val restored = savedInstanceState != null
            TramaLog.d(
                TAG,
                "onCreate ${describe(activity)} " +
                    (if (restored) "RESTAURADA por el sistema (estado guardado)" else "NUEVA") +
                    " intent=${activity.intent?.let(::describeIntent)} vivas=${describeAlive()}"
            )
            // Privacidad (solo TV, Android 13+): que el sistema no guarde en Recientes una captura de
            // la última pantalla. No afecta a las capturas que haga el usuario ni a la navegación.
            if (television && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.setRecentsScreenshotEnabled(false)
            }
            if (!restored && discardIfDuplicatePlayer(activity)) return
            if (isPlayer(activity)) closeOtherPlayers(activity)
            val twins = alive.count { it.javaClass == activity.javaClass && it.taskId == activity.taskId && !it.isFinishing }
            if (twins > 1 && isMainTaskScreen(activity)) {
                TramaLog.w(TAG, "¡ATENCIÓN! $twins instancias de ${activity.javaClass.simpleName} en la tarea ${activity.taskId}: ${describeAlive()}")
            }
            // Recreada por Android tras destruirse el proceso: si había una suspensión apuntada,
            // se decide aquí (esta pantalla es la de arriba de la tarea), antes de montar nada.
            if (restored && isMainTaskScreen(activity)) resolveSuspension(activity)
            // Android recrea la pantalla que había al destruirse el proceso, pero hubo una
            // suspensión por medio: esa pantalla ya no toca (salvo el VOD en curso, que tiene
            // prioridad). Se descarta antes de que monte nada (los reproductores salen de su
            // onCreate al verse terminando) y queda la raíz en Inicio.
            if (television && restored && pendingHome && isMainTaskScreen(activity) && !isRoot(activity) &&
                activity !in openedAfterSuspend
            ) {
                TramaLog.d(TAG, "DECISIÓN: restauración descartada por suspensión anterior, se cierra ${describe(activity)}")
                activity.finish()
            } else if (television && !restored && pendingHome && isMainTaskScreen(activity) && !isRoot(activity)) {
                openedAfterSuspend.add(activity)
            } else if (restored && !isRoot(activity)) {
                TramaLog.d(TAG, "DECISIÓN: restauración legítima del sistema, se conserva ${describe(activity)}")
            }
        }

        override fun onActivityStarted(activity: Activity) {
            // Las ventanas de aviso (tarea propia, encima de otra app) no cuentan como "Trama a la vista".
            if (!isMainTaskScreen(activity)) {
                TramaLog.d(TAG, "onStart ${describe(activity)} (ventana de aviso)")
                return
            }
            val fromBackground = startedCount == 0
            startedCount++
            TramaLog.d(TAG, "onStart ${describe(activity)}" + if (fromBackground) " — Trama VUELVE a primer plano" else "")
            if (fromBackground) onReturnToForeground()
            if (!television || activity.isFinishing) return
            // No solo al volver de segundo plano: al cerrarse la pantalla de arriba arranca la raíz,
            // y es ahí (ya sin el estado guardado) donde la vuelta a Inicio queda hecha del todo.
            if (pendingHome) {
                applyHome("reapertura tras una suspensión")
            } else if (fromBackground) {
                TramaLog.d(TAG, "DECISIÓN: se conserva el estado anterior tal cual, en la misma instancia")
            }
        }

        override fun onActivityResumed(activity: Activity) {
            resumed = activity
            TramaLog.d(TAG, "onResume ${describe(activity)}")
        }

        override fun onActivityPaused(activity: Activity) {
            if (resumed === activity) resumed = null
            TramaLog.d(TAG, "onPause ${describe(activity)}")
            // La raíz se cierra por cualquier otra vía (temporizador de autoapagado...): también es
            // una salida real, no "Trama tapada por otra app".
            if (isRoot(activity) && activity.isFinishing) lastUserExitElapsedMs = SystemClock.elapsedRealtime()
        }

        override fun onActivityStopped(activity: Activity) {
            TramaLog.d(TAG, "onStop ${describe(activity)}")
            if (!isMainTaskScreen(activity)) return
            startedCount = (startedCount - 1).coerceAtLeast(0)
            if (startedCount == 0 && !activity.isChangingConfigurations && !activity.isFinishing) {
                backgroundedAtElapsedMs = SystemClock.elapsedRealtime()
                if (television) prefs()?.backgroundedAtElapsedMs = backgroundedAtElapsedMs
                val interactive = activity.getSystemService(PowerManager::class.java)?.isInteractive != false
                TramaLog.d(
                    TAG,
                    if (interactive) "SEGUNDO PLANO con la pantalla encendida (HOME u otra app): no se toca nada, se conserva ${describeAlive()}"
                    else "SEGUNDO PLANO con la pantalla apagada (suspensión)"
                )
            }
        }

        override fun onActivityDestroyed(activity: Activity) {
            alive.remove(activity)
            openedAfterSuspend.remove(activity)
            if (resumed === activity) resumed = null
            val why = when {
                activity.isChangingConfigurations -> "recreación por cambio de configuración"
                activity.isFinishing -> "cerrada (finish)"
                else -> "destruida por el sistema (se podrá restaurar)"
            }
            TramaLog.d(TAG, "onDestroy ${describe(activity)}: $why; quedan=${describeAlive()}")
            if (isRoot(activity) && activity.isFinishing && alive.none { isRoot(it) }) {
                TramaLog.d(TAG, "SALIDA REAL: la Activity raíz se ha cerrado; la próxima apertura será un arranque limpio en Inicio")
            }
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
            TramaLog.d(TAG, "onSaveInstanceState ${describe(activity)}")
        }
    }

    /** `onNewIntent` de una Activity raíz: instancia REUTILIZADA, no creada. */
    fun logNewIntent(activity: Activity, intent: Intent) {
        TramaLog.d(TAG, "onNewIntent ${describe(activity)} REUTILIZADA intent=${describeIntent(intent)}")
    }

    /** Sin extras: llevan títulos y URL de canales (credenciales del proveedor en la ruta). */
    private fun describeIntent(intent: Intent): String {
        return "{act=${intent.action} cat=${intent.categories} pkg=${intent.`package`} flg=0x${Integer.toHexString(intent.flags)}}"
    }
}
