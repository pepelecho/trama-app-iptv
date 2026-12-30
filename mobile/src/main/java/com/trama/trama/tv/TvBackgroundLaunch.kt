package com.trama.trama.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.core.net.toUri
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.options.TvOptionsConfirmDialog
import com.trama.trama.ui.androidtv.reminders.TvReminderPresenter
import com.trama.trama.ui.androidtv.reminders.TvReminderWakeActivity
import com.trama.trama.ui.launch.AppLifecycle
import com.trama.trama.ui.launch.RootActivityLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Abrir Trama "sola" en Android TV (al encender, al despertar, al saltar un recordatorio).
 *
 * Desde Android 10 una app en segundo plano no puede lanzar una Activity salvo excepciones; la
 * única al alcance de una app normal en TV es tener concedido "Mostrar sobre otras aplicaciones"
 * (`SYSTEM_ALERT_WINDOW`). En el Google TV Streamer la pantalla de ese permiso existe
 * (`com.android.tv.settings/.device.apps.specialaccess.SystemAlertActivity`); en otros
 * dispositivos puede no existir, de ahí la nota "puede que no funcione en todos los dispositivos"
 * de las opciones que dependen de esto.
 */
object TvBackgroundLaunch {

    private const val TAG = "TvBackgroundLaunch"

    fun canLaunchFromBackground(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun overlaySettingsIntent(context: Context): Intent? {
        val withPackage = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
        if (withPackage.resolveActivity(context.packageManager) != null) return withPackage
        val generic = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        return generic.takeIf { it.resolveActivity(context.packageManager) != null }
    }

    /** Extra que marca el intent como una reapertura automática (boot/wake), no un toque del
     *  usuario -- [TvMainActivity] lo usa para saber si debe intentar reproducir el último canal
     *  aunque su instancia ya existiera (`onNewIntent`, tarea reutilizada). */
    const val EXTRA_AUTO_LAUNCH = "com.trama.trama.tv.EXTRA_AUTO_LAUNCH"

    /**
     * "Abrir al encender": pone Trama delante. Si Trama ya está A LA VISTA no hace nada. Si su
     * tarea ya existe se trae al frente TAL CUAL (sin intent, ver [AppLifecycle.bringToFront]);
     * solo cuando no hay tarea se arranca de verdad la Activity raíz. Nunca se usa
     * `FLAG_ACTIVITY_CLEAR_TOP`: cerraba de golpe lo que hubiera sobre [TvMainActivity] y dejaba
     * la tarea con un intent distinto al del launcher (ver `RootActivityLaunch`).
     *
     * "A la vista" = hay una Activity de Trama reanudada ahora mismo. Antes se miraba si el
     * PROCESO estaba en primer plano, y eso fallaba justo al despertar: la Activity que quedó
     * abierta al dormir se reanuda un instante, el proceso cuenta como "en primer plano", se
     * saltaba el relanzamiento... y acto seguido Google TV ponía su pantalla de inicio encima.
     */
    fun launchHome(context: Context, reason: String): Boolean {
        if (TvReminderPresenter.visibleActivity() != null) {
            TramaLog.d(TAG, "No se relanza Trama ($reason): ya está a la vista")
            return false
        }
        return bringTramaToFront(context, reason, allowReuseIntent = false)
    }

    /**
     * Un recordatorio ha despertado el televisor ([TvReminderWakeActivity]): solo se pone Trama
     * delante. Qué se ve lo decide `AppLifecycle` al volver a verse, como en cualquier despertar
     * (siempre una entrada limpia: VOD en curso > último canal > Inicio).
     */
    fun openAfterReminderWake(context: Context) {
        bringTramaToFront(context, "recordatorio que despierta", allowReuseIntent = true)
    }

    /**
     * "Abrir tras despertar del modo suspensión" ([TvWakeWatchService], al recibir `SCREEN_ON`;
     * el fin del salvapantallas no abre Trama).
     *
     * Al despertar con el botón de encendido Google TV pone su pantalla de inicio encima (visto en
     * el Streamer: HOME a los ~50 ms y otra vez hacia 1 s, a veces más tarde), y la pantalla de
     * Trama que quedó abierta se reanuda un instante antes de quedar tapada. Antes se esperaban 2 s
     * fijos y, si en ese momento Trama "ya estaba a la vista", se daba por terminado: si el
     * launcher la tapaba después, nadie la volvía a traer. Ahora se trae en el acto y se VIGILA
     * durante [WAKE_WATCH_MS]: cada vez que deja de verse se vuelve a traer, hasta
     * [WAKE_MAX_ATTEMPTS] veces.
     *
     * Aquí SOLO se pone Trama delante. Qué se ve lo decide `AppLifecycle` en cuanto Trama vuelve a
     * verse: siempre una entrada limpia (VOD en curso > último canal > Inicio).
     */
    fun launchAfterWake(context: Context) {
        val appContext = context.applicationContext
        val container = TramaApplication.from(appContext).container
        wakeLaunchJob?.cancel()
        wakeLaunchJob = container.applicationScope.launch(Dispatchers.Main) {
            val startedAt = SystemClock.elapsedRealtime()
            val watchUntil = startedAt + WAKE_WATCH_MS
            var attempts = 0
            var visibleSince = 0L
            while (SystemClock.elapsedRealtime() < watchUntil) {
                // El usuario ha salido de Trama a propósito (BACK hasta salir): no es el launcher
                // tapándola. Sin esto se volvía a abrir Trama entera (con su último canal) justo al
                // cerrarla, visto en el Streamer como "otra Trama y otro reproductor encima".
                if (AppLifecycle.lastUserExitElapsedMs >= startedAt) {
                    TramaLog.d(TAG, "Despertar: el usuario ha salido de Trama; se deja de vigilar")
                    return@launch
                }
                if (AppLifecycle.isMainTaskVisible()) {
                    val now = SystemClock.elapsedRealtime()
                    if (visibleSince == 0L) visibleSince = now
                    // A la vista y estable: el launcher de Google TV solo la tapa en el primer
                    // segundo tras despertar. Lo que pase después lo hace el usuario.
                    if (now - visibleSince >= WAKE_SETTLED_VISIBLE_MS) {
                        TramaLog.d(TAG, "Despertar: Trama a la vista y estable; se deja de vigilar")
                        return@launch
                    }
                    delay(WAKE_POLL_MS)
                    continue
                }
                visibleSince = 0L
                if (attempts >= WAKE_MAX_ATTEMPTS) {
                    TramaLog.w(TAG, "Despertar: Trama sigue sin verse tras $attempts intentos; se deja")
                    return@launch
                }
                attempts++
                // Primer intento sin intent (moveToFront); si el sistema no lo puso delante, los
                // siguientes con el intent del launcher, que reutiliza la misma tarea.
                val opened = bringTramaToFront(
                    appContext,
                    "despertar, intento $attempts",
                    allowReuseIntent = attempts > 1
                )
                if (!opened) return@launch
                delay(WAKE_VERIFY_MS)
            }
            TramaLog.d(TAG, "Despertar: vigilancia terminada ($attempts veces traída al frente)")
        }
    }

    /**
     * Pone Trama delante SIN crear una segunda instancia:
     *  1. hay tarea -> `AppTask.moveToFront()` (no lleva intent: no puede crear nada);
     *  2. ([allowReuseIntent]) hay tarea pero lo anterior no bastó -> el intent EXACTO del
     *     launcher con solo `NEW_TASK`: Android reutiliza la tarea tal cual (y si aun así apilara
     *     una raíz, `RootActivityLaunch.isRedundantLauncherInstance` la descarta al nacer);
     *  3. no hay tarea -> arranque de verdad de la Activity raíz (la única instancia).
     */
    private fun bringTramaToFront(context: Context, reason: String, allowReuseIntent: Boolean): Boolean {
        if (!canLaunchFromBackground(context)) {
            TramaLog.w(TAG, "No se abre Trama ($reason): falta el permiso de mostrar sobre otras apps")
            return false
        }
        val hadTask = AppLifecycle.bringToFront(context, reason)
        if (hadTask && !allowReuseIntent) return true
        // Arranque de verdad ya pedido hace un momento (la vigilancia del despertar reintenta y el
        // despertar por recordatorio pide lo mismo a la vez): la tarea aún puede no figurar en
        // `appTasks`, y un segundo arranque creaba OTRA tarea con otra Trama completa encima.
        val now = SystemClock.elapsedRealtime()
        if (!hadTask && now - lastRootStartElapsedMs < ROOT_START_DEDUPE_MS) {
            TramaLog.d(TAG, "No se arranca otra Trama ($reason): ya se pidió hace ${now - lastRootStartElapsedMs}ms")
            return true
        }
        if (!hadTask) lastRootStartElapsedMs = now
        val intent = RootActivityLaunch.intent(context).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Con tarea existente NO: llegaría a la raíz por onNewIntent y abriría el último canal
            // aunque la suspensión hubiera sido corta. Ahí decide AppLifecycle, no este intent.
            if (!hadTask) putExtra(EXTRA_AUTO_LAUNCH, true)
        }
        return runCatching { context.applicationContext.startActivity(intent) }
            .onSuccess {
                TramaLog.d(TAG, if (hadTask) "Trama traída al frente con el intent del launcher ($reason)" else "Trama arrancada ($reason): no había tarea")
            }
            .onFailure { TramaLog.w(TAG, "No se pudo abrir Trama ($reason)", it) }
            .isSuccess
    }

    private var wakeLaunchJob: Job? = null
    @Volatile private var lastRootStartElapsedMs = 0L
    private const val ROOT_START_DEDUPE_MS = 5_000L
    private const val WAKE_WATCH_MS = 10_000L
    private const val WAKE_POLL_MS = 250L
    private const val WAKE_SETTLED_VISIBLE_MS = 2_000L
    private const val WAKE_VERIFY_MS = 1_500L
    private const val WAKE_MAX_ATTEMPTS = 4

    /**
     * Si falta el permiso, explica por qué hace falta y ofrece abrir los ajustes del sistema.
     * Devuelve `true` si el permiso ya está concedido.
     */
    fun promptPermissionIfNeeded(activity: Activity): Boolean {
        if (canLaunchFromBackground(activity)) return true
        val settingsIntent = overlaySettingsIntent(activity)
        TvOptionsConfirmDialog.show(
            context = activity,
            title = activity.getString(R.string.tv_background_launch_permission_title),
            message = activity.getString(
                if (settingsIntent != null) R.string.tv_background_launch_permission_message
                else R.string.tv_background_launch_permission_unavailable
            ),
            negativeLabel = activity.getString(R.string.reminder_reliability_later_button),
            positiveLabel = activity.getString(
                if (settingsIntent != null) R.string.recording_storage_open_settings else android.R.string.ok
            )
        ) {
            settingsIntent?.let { intent -> runCatching { activity.startActivity(intent) } }
        }
        return false
    }
}
