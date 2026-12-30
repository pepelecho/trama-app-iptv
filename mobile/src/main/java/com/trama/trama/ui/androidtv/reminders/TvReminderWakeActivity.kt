package com.trama.trama.ui.androidtv.reminders

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import com.trama.trama.core.util.TramaLog
import com.trama.trama.tv.TvBackgroundLaunch
import com.trama.trama.ui.common.TramaAppCompatActivity

/**
 * Pantalla invisible que ENCIENDE el televisor cuando salta un recordatorio con el dispositivo en
 * suspensión (opción "Despertar tras el modo de suspensión") y, en cuanto está encendido, abre
 * Trama como en un arranque automático y se cierra. El aviso sale después encima del reproductor
 * o de Inicio ([TvReminderPresenter]).
 *
 * Por qué hace falta: lo único que despierta de forma fiable desde una app es una Activity recién
 * lanzada con `turnScreenOn` (confirmado en el Streamer: `Waking up from Asleep ...
 * handleTurnScreenOn`). `TvMainActivity` y el reproductor no lo llevan — abrirlos con la pantalla
 * apagada los dejaba reproduciendo a oscuras — y el wake lock con `ACQUIRE_CAUSES_WAKEUP` está
 * condicionado desde Android 14 al permiso `TURN_SCREEN_ON`.
 */
class TvReminderWakeActivity : TramaAppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var startedAtUptimeMs = 0L
    private var opened = false

    private val waitUntilAwake = object : Runnable {
        override fun run() {
            val awake = getSystemService(PowerManager::class.java)?.isInteractive != false
            val waitedMs = SystemClock.uptimeMillis() - startedAtUptimeMs
            if (awake || waitedMs >= MAX_WAIT_MS) {
                if (!awake) TramaLog.w(TAG, "El televisor no ha despertado en ${MAX_WAIT_MS}ms; se abre Trama igualmente")
                openTrama()
            } else {
                handler.postDelayed(this, POLL_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Hace falta una ventana real: el sistema enciende la pantalla al ir a dibujarla.
        setContentView(View(this))
        startedAtUptimeMs = SystemClock.uptimeMillis()
        // Desde onCreate y no desde onResume: con el dispositivo dormido una Activity puede no
        // llegar a reanudarse, y aun así hay que acabar abriendo Trama (el aviso queda pendiente).
        handler.post(waitUntilAwake)
    }

    override fun onDestroy() {
        handler.removeCallbacks(waitUntilAwake)
        super.onDestroy()
    }

    private fun openTrama() {
        if (opened) return
        opened = true
        // Sin lanzar otra TvMainActivity con CLEAR_TOP: se prepara Inicio en la instancia que ya
        // existe y se trae su tarea al frente (o se arranca, si no había ninguna).
        runCatching { TvBackgroundLaunch.openAfterReminderWake(this) }
            .onFailure { TramaLog.w(TAG, "No se pudo abrir Trama tras despertar", it) }
        finish()
    }

    companion object {
        private const val TAG = "TvReminderWake"
        private const val POLL_MS = 100L
        private const val MAX_WAIT_MS = 4_000L

        fun createIntent(context: Context): Intent =
            Intent(context.applicationContext, TvReminderWakeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
    }
}
