package com.trama.trama.ui.player.sleep

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.trama.trama.R
import com.trama.trama.core.util.TramaLog
import com.trama.trama.ui.common.floating.FloatingCardHost
import com.trama.trama.ui.launch.AppLifecycle
import java.lang.ref.WeakReference

/**
 * Temporizador de autoapagado de TODA la aplicación (antes vivía en cada reproductor y se perdía
 * al salir de él). Se elige desde los ajustes del reproductor (directo o VOD), pero sigue contando
 * al cambiar de canal, ir a la guía, abrir otro canal o un VOD, pasar al siguiente episodio o
 * volver a Inicio cuando termina una película. Solo lo para el usuario (Desactivado / Cancelar)
 * o una suspensión del televisor.
 *
 * Al cumplirse cierra Trama entera desde la pantalla que haya (reproductor + pantalla principal),
 * sin matar el proceso: una grabación programada en curso sigue. 60 s antes enseña un aviso
 * discreto ([SleepTimerWarningCard]) con "+30 min" y "Cancelar temporizador".
 *
 * Cuenta en tiempo real (`elapsedRealtime`). Suspensión del televisor con el
 * temporizador activo = cumplido: se cancela, para que no cierre Trama horas después, cuando el
 * usuario ya está viendo otra cosa.
 *
 * "Al finalizar reproducción" (solo VOD) no es un tiempo: va ligado a ESE reproductor de VOD
 * ([scheduleEndOfPlayback]); si el usuario sale de él sin que termine, se cancela.
 */
@SuppressLint("StaticFieldLeak") // applicationContext, no una Activity.
object AppSleepTimer {

    private const val TAG = "SleepTimer"

    enum class EndReason { MINUTES_ELAPSED, PLAYBACK_ENDED }

    /** Valor de "Al finalizar reproducción" en [selectedMinutes] y en los menús. */
    const val END_OF_PLAYBACK = -1

    private const val WARNING_BEFORE_MS = 60_000L
    private const val EXTEND_MINUTES = 30

    /**
     * El aviso de fin llega mucho más tarde de lo debido (proceso congelado en segundo plano) y
     * Trama vuelve a estar a la vista: el usuario ha vuelto a propósito, no se le cierra en la cara.
     */
    private const val LATE_FIRE_TOLERANCE_MS = 2 * 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var minutes: Int? = null
    private var deadlineElapsedMs = 0L
    private var endOfPlaybackOwner: WeakReference<Any>? = null

    private val warningRunnable = Runnable { showWarning() }
    private val expireRunnable = Runnable { onDeadlineReached() }

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    /** Minutos elegidos, [END_OF_PLAYBACK], o `null` si está desactivado. */
    fun selectedMinutes(): Int? = when {
        endOfPlaybackOwner?.get() != null -> END_OF_PLAYBACK
        else -> minutes
    }

    /** Lo que falta para el cierre, o `null` si no hay cuenta de minutos en marcha. */
    fun remainingMs(): Long? {
        if (minutes == null) return null
        return (deadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    }

    fun scheduleMinutes(value: Int) {
        clear()
        minutes = value
        deadlineElapsedMs = SystemClock.elapsedRealtime() + value * 60_000L
        TramaLog.d(TAG, "Activado: $value min")
        arm()
    }

    /** "Al finalizar reproducción" del reproductor de VOD [owner]. */
    fun scheduleEndOfPlayback(owner: Any) {
        clear()
        endOfPlaybackOwner = WeakReference(owner)
        TramaLog.d(TAG, "Activado: al finalizar la reproducción")
    }

    /** El contenido de [owner] terminó. `true` = era el que esperaba el temporizador: Trama se cierra. */
    fun onPlaybackEnded(owner: Any): Boolean {
        if (endOfPlaybackOwner?.get() !== owner) return false
        expire(EndReason.PLAYBACK_ENDED)
        return true
    }

    /** El reproductor [owner] se cierra sin terminar: "al finalizar reproducción" ya no aplica. */
    fun onPlaybackOwnerClosed(owner: Any) {
        if (endOfPlaybackOwner?.get() !== owner) return
        endOfPlaybackOwner = null
        TramaLog.d(TAG, "Cancelado: se cerró el VOD que esperaba terminar")
    }

    fun cancel() {
        if (selectedMinutes() != null) TramaLog.d(TAG, "Cancelado por el usuario")
        clear()
    }

    /** Suspensión del televisor: el temporizador ya ha cumplido su función. */
    fun onDeviceSuspended() {
        if (selectedMinutes() == null) return
        TramaLog.d(TAG, "Cancelado: el televisor se ha suspendido")
        clear()
    }

    /** "+30 min" del aviso: quedan 30 minutos desde ahora. */
    internal fun extendFromWarning() {
        scheduleMinutes(EXTEND_MINUTES)
        appContext?.let { context ->
            Toast.makeText(
                context,
                context.getString(R.string.player_sleep_timer_set_duration, SleepTimerFormat.duration(context, EXTEND_MINUTES * 60_000L)),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    internal fun cancelFromWarning() {
        cancel()
        appContext?.let { Toast.makeText(it, R.string.player_sleep_timer_cancelled, Toast.LENGTH_SHORT).show() }
    }

    // ------------------------------------------------------------------ interno

    private fun arm() {
        handler.removeCallbacks(warningRunnable)
        handler.removeCallbacks(expireRunnable)
        val remaining = remainingMs() ?: return
        if (remaining > WARNING_BEFORE_MS) {
            handler.postDelayed(warningRunnable, remaining - WARNING_BEFORE_MS)
        } else {
            showWarning()
        }
        handler.postDelayed(expireRunnable, remaining)
    }

    private fun showWarning() {
        if (remainingMs() == null) return
        // Con Trama en segundo plano no se avisa encima de otra app: se cerrará igualmente.
        if (!AppLifecycle.hasVisibleScreen()) return
        FloatingCardHost.show(SleepTimerWarningCard())
    }

    private fun onDeadlineReached() {
        if (minutes == null) return
        val lateMs = SystemClock.elapsedRealtime() - deadlineElapsedMs
        if (lateMs > LATE_FIRE_TOLERANCE_MS && AppLifecycle.hasVisibleScreen()) {
            TramaLog.d(TAG, "Vencido con ${lateMs / 1000}s de retraso y Trama a la vista: se cancela sin cerrar")
            clear()
            return
        }
        expire(EndReason.MINUTES_ELAPSED)
    }

    private fun expire(reason: EndReason) {
        clear()
        TramaLog.d(TAG, "Cumplido ($reason): se cierra Trama")
        val context = appContext
        if (context != null && reason == EndReason.MINUTES_ELAPSED && AppLifecycle.hasVisibleScreen()) {
            Toast.makeText(context, R.string.player_sleep_timer_expired, Toast.LENGTH_SHORT).show()
        }
        // El corte real del motor (hardStop + release) lo hace el onDestroy de cada reproductor
        // dentro de la misma secuencia de cierre; su onStop aún guarda posiciones (VOD, catch-up).
        AppLifecycle.closeAllScreens("temporizador de autoapagado")
    }

    private fun clear() {
        handler.removeCallbacks(warningRunnable)
        handler.removeCallbacks(expireRunnable)
        minutes = null
        deadlineElapsedMs = 0L
        endOfPlaybackOwner = null
        FloatingCardHost.dismiss(SleepTimerWarningCard.KEY)
    }
}
