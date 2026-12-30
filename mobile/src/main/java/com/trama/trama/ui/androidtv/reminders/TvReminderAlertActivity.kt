package com.trama.trama.ui.androidtv.reminders

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import com.trama.trama.R
import com.trama.trama.ui.common.TramaAppCompatActivity

/**
 * Aviso de recordatorio de Android TV con el televisor encendido y OTRA app a la vista (ver
 * [TvReminderPresenter] y [TvReminderWaker]; al despertar de la suspensión no se usa: ahí se abre
 * Trama y el aviso sale encima del reproductor o de Inicio). Ventana
 * transparente con la misma franja superior que el aviso dentro de la app
 * ([TvReminderBannerController]): Ver / Posponer / Descartar; BACK = Descartar.
 * Se muestra sobre la pantalla de bloqueo y enciende la pantalla (`setTurnScreenOn`).
 */
class TvReminderAlertActivity : TramaAppCompatActivity() {

    private var controller: TvReminderBannerController? = null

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
        setContentView(R.layout.activity_tv_reminder_alert)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                controller?.dismissFromBack() ?: finish()
            }
        })
        bind(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        bind(intent)
    }

    override fun onDestroy() {
        controller?.stop()
        controller = null
        super.onDestroy()
    }

    private fun bind(intent: Intent) {
        controller?.stop()
        controller = null
        val alert = TvReminderAlert.fromIntent(intent)
        if (alert == null) {
            finish()
            return
        }
        val banner = findViewById<View>(R.id.tvReminderAlertBanner)
        if (intent.getBooleanExtra(EXTRA_WATCH_NOW, false)) {
            // "Ver" pulsado en el aviso flotante con otra app delante: esta ventana invisible solo
            // hace de anfitriona del posible PIN parental y abre el canal en la tarea principal.
            banner.visibility = View.GONE
            val channel = alert.channel ?: return finish()
            TvReminderPresenter.watch(this, channel) { finish() }
            return
        }
        TvReminderPresenter.onShownByAlertActivity(alert)

        banner.visibility = View.VISIBLE
        controller = TvReminderBannerController(
            root = banner,
            alert = alert,
            onWatch = {
                TvReminderPresenter.clearNotification(this, alert.itemKey)
                val channel = alert.channel
                if (channel == null) {
                    finish()
                } else {
                    // La franja desaparece ya; la Activity sigue viva (transparente) mientras dure
                    // el posible diálogo del PIN parental, que necesita una Activity donde vivir.
                    banner.visibility = View.GONE
                    TvReminderPresenter.watch(this, channel) { finish() }
                }
            },
            onLater = {
                TvReminderPresenter.snooze(this, alert)
                finish()
            },
            onDismiss = {
                TvReminderPresenter.clearNotification(this, alert.itemKey)
                finish()
            }
        ).also { it.start() }
    }

    companion object {
        private const val EXTRA_WATCH_NOW = "com.trama.trama.tv.reminder.WATCH_NOW"

        /** Solo abrir el canal del aviso (sin enseñar la franja): ver [bind]. */
        fun createWatchIntent(context: Context, alert: TvReminderAlert): Intent =
            createIntent(context, alert).putExtra(EXTRA_WATCH_NOW, true)

        fun createIntent(context: Context, alert: TvReminderAlert): Intent =
            Intent(context, TvReminderAlertActivity::class.java).apply {
                alert.writeTo(this)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
    }
}
