package com.trama.trama.ui.androidtv.reminders

import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.trama.trama.R
import java.util.Date

/**
 * Lógica del aviso de recordatorio de Android TV (`view_tv_reminder_banner`), compartida por el
 * diálogo que sale encima de la pantalla actual ([TvReminderPresenter]) y por
 * [TvReminderAlertActivity]: pinta el aviso, lleva la cuenta atrás y reparte las tres acciones.
 *
 * Cuenta atrás: va en el botón "Ver" y, al llegar a cero sin que el usuario haya elegido nada, se
 * ejecuta "Ver" (el recordatorio lleva al canal, como en los descodificadores de operador). Si el
 * canal no está en las listas del usuario no hay "Ver": la cuenta va en "Descartar" y solo cierra.
 * Para que al agotarse solo se cierre siempre, basta con poner [AUTO_WATCH_ON_TIMEOUT] a `false`.
 *
 * Cada acción se entrega UNA sola vez ([finished]); quien crea el controlador es quien cierra la
 * ventana dentro de esos callbacks.
 */
class TvReminderBannerController(
    private val root: View,
    private val alert: TvReminderAlert,
    private val onWatch: () -> Unit,
    private val onLater: () -> Unit,
    private val onDismiss: () -> Unit,
    /**
     * Fin de la cuenta atrás (`uptimeMillis`) si ya empezó en otra pantalla: el aviso flotante se
     * vuelve a pintar al pasar de una pantalla a otra y la cuenta no debe empezar de cero.
     * `null` = empieza ahora.
     */
    countdownEndsAtUptimeMs: Long? = null,
    /** Avisos que esperan detrás de este (se enseñan al resolverlo): "+1 recordatorio más". */
    private val queuedCount: () -> Int = { 0 },
    /**
     * `false` = al agotarse la cuenta solo se cierra, aunque haya canal. Lo usan los avisos que
     * esperaron en cola mientras el usuario atendía otro: no deben cambiarle de canal solos.
     */
    autoWatchOnTimeout: Boolean = true
) {

    private val logo: ImageView = root.findViewById(R.id.ivReminderBannerLogo)
    private val title: TextView = root.findViewById(R.id.tvReminderBannerTitle)
    private val meta: TextView = root.findViewById(R.id.tvReminderBannerMeta)
    private val viewButton: TextView = root.findViewById(R.id.btnReminderBannerView)
    private val laterButton: TextView = root.findViewById(R.id.btnReminderBannerLater)
    private val dismissButton: TextView = root.findViewById(R.id.btnReminderBannerDismiss)

    private val canWatch = alert.channel != null
    private val watchesOnTimeout = canWatch && AUTO_WATCH_ON_TIMEOUT && autoWatchOnTimeout
    val countdownEndsAtUptimeMs: Long = countdownEndsAtUptimeMs
        ?: (SystemClock.uptimeMillis() + COUNTDOWN_SECONDS * 1_000L)
    private val remainingSeconds: Int
        get() = ((countdownEndsAtUptimeMs - SystemClock.uptimeMillis() + 999L) / 1_000L).toInt()
    private var shownAtUptimeMs = 0L
    private var finished = false

    private val tick = object : Runnable {
        override fun run() {
            if (finished) return
            if (remainingSeconds <= 0) {
                if (watchesOnTimeout) finish(onWatch) else finish(onDismiss)
                return
            }
            renderCountdown()
            renderMeta()
            root.postDelayed(this, 1_000L)
        }
    }

    fun start() {
        shownAtUptimeMs = SystemClock.uptimeMillis()
        title.text = alert.title
        bindLogo()
        renderMeta()
        renderCountdown()

        viewButton.isVisible = canWatch
        wire(viewButton) { finish(onWatch) }
        wire(laterButton) { finish(onLater) }
        wire(dismissButton) { finish(onDismiss) }

        val buttons = listOf(viewButton, laterButton, dismissButton).filter { it.isVisible }
        buttons.forEachIndexed { index, button ->
            // Extremos apuntan a sí mismos: el foco no se escapa a la pantalla de debajo.
            button.nextFocusLeftId = buttons.getOrElse(index - 1) { button }.id
            button.nextFocusRightId = buttons.getOrElse(index + 1) { button }.id
            button.nextFocusUpId = button.id
            button.nextFocusDownId = button.id
        }
        // Foco inicial en "Posponer": si el aviso aparece justo cuando el usuario pulsa OK para
        // otra cosa, lo peor que pasa es que se pospone, no que le cambie de canal.
        laterButton.post { laterButton.requestFocus() }
        root.postDelayed(tick, 1_000L)
    }

    /** La ventana se cierra por fuera (BACK, Activity destruida...): para la cuenta atrás. */
    fun stop() {
        finished = true
        root.removeCallbacks(tick)
        Glide.with(logo.context.applicationContext).clear(logo)
    }

    /** BACK equivale a "Descartar". */
    fun dismissFromBack() = finish(onDismiss)

    private fun finish(action: () -> Unit) {
        if (finished) return
        finished = true
        root.removeCallbacks(tick)
        action()
    }

    private fun wire(button: View, onActivate: () -> Unit) {
        button.setOnClickListener { if (acceptsInput()) onActivate() }
        button.setOnKeyListener { _, keyCode, event ->
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    // Se actúa al SOLTAR y solo si la pulsación empezó con el aviso ya visible:
                    // un OK que el usuario tenía a medias para la pantalla de debajo no cuenta.
                    if (event.action == KeyEvent.ACTION_UP && event.downTime >= shownAtUptimeMs && acceptsInput()) {
                        onActivate()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun acceptsInput(): Boolean =
        SystemClock.uptimeMillis() - shownAtUptimeMs >= INPUT_GUARD_MS

    private fun bindLogo() {
        if (alert.logoUrl.isBlank()) {
            logo.setImageResource(R.drawable.image_not_found)
            return
        }
        Glide.with(logo.context.applicationContext)
            .load(alert.logoUrl)
            .placeholder(R.drawable.image_not_found)
            .error(R.drawable.image_not_found)
            .into(logo)
    }

    private fun renderCountdown() {
        val context = root.context
        val viewLabel = context.getString(R.string.reminder_action_view)
        val dismissLabel = context.getString(R.string.reminder_action_dismiss)
        if (watchesOnTimeout) {
            viewButton.text = context.getString(R.string.tv_reminder_banner_countdown, viewLabel, remainingSeconds)
            dismissButton.text = dismissLabel
        } else {
            if (canWatch) viewButton.text = viewLabel
            dismissButton.text = context.getString(R.string.tv_reminder_banner_countdown, dismissLabel, remainingSeconds)
        }
    }

    private fun renderMeta() {
        val context = root.context
        if (alert.startTimeMs <= 0L) {
            meta.text = SpannableStringBuilder(alert.body).appendQueued()
            return
        }
        val timeFormat = DateFormat.getTimeFormat(context)
        val start = timeFormat.format(Date(alert.startTimeMs))
        val schedule = if (alert.endTimeMs > alert.startTimeMs) {
            context.getString(R.string.tv_reminder_banner_time_range, start, timeFormat.format(Date(alert.endTimeMs)))
        } else {
            start
        }
        val text = SpannableStringBuilder(schedule)
        if (alert.channelName.isNotBlank()) text.append("  ·  ").append(alert.channelName)
        text.append("    ")
        val relativeStart = text.length
        text.append(relativeLabel())
        text.setSpan(
            ForegroundColorSpan(context.getColor(R.color.tv_options_focus)),
            relativeStart,
            text.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        meta.text = text.appendQueued()
    }

    /** Se repinta cada segundo con la cuenta atrás, así que el número sigue a la cola en vivo. */
    private fun SpannableStringBuilder.appendQueued(): SpannableStringBuilder {
        val queued = queuedCount()
        if (queued <= 0) return this
        if (isNotEmpty()) append("    ")
        append(root.resources.getQuantityString(R.plurals.tv_reminder_banner_more, queued, queued))
        return this
    }

    private fun relativeLabel(): String {
        val resources = root.resources
        val untilStartMs = alert.startTimeMs - System.currentTimeMillis()
        return when {
            untilStartMs > NOW_THRESHOLD_MS -> {
                // Hacia arriba: a 1 min 40 s del inicio se dice "en 2 minutos", como la notificación.
                val minutes = ((untilStartMs + MS_PER_MINUTE - 1) / MS_PER_MINUTE).toInt()
                resources.getQuantityString(R.plurals.tv_reminder_banner_in_minutes, minutes, minutes)
            }
            untilStartMs > -MS_PER_MINUTE -> resources.getString(R.string.tv_reminder_banner_now)
            else -> {
                val minutes = (-untilStartMs / MS_PER_MINUTE).toInt()
                resources.getQuantityString(R.plurals.tv_reminder_banner_started_minutes_ago, minutes, minutes)
            }
        }
    }

    companion object {
        private const val COUNTDOWN_SECONDS = 30
        private const val AUTO_WATCH_ON_TIMEOUT = true
        private const val INPUT_GUARD_MS = 400L
        private const val NOW_THRESHOLD_MS = 30_000L
        private const val MS_PER_MINUTE = 60_000L
    }
}
