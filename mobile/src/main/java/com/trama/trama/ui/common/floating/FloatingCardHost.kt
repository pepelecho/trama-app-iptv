package com.trama.trama.ui.common.floating

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.trama.trama.R
import com.trama.trama.core.util.TramaLog
import java.lang.ref.WeakReference

/**
 * Avisos flotantes de Trama (recordatorio, autoapagado) que NO pertenecen a ninguna pantalla:
 * siguen a la vista al pasar de Inicio al reproductor, a la guía o a un VOD.
 *
 * Dos formas de enseñarlos, elegidas en cada [show]:
 *  - TV con "Mostrar sobre otras aplicaciones" concedido: una ventana superpuesta propia de la
 *    aplicación (`TYPE_APPLICATION_OVERLAY`). No depende de ninguna Activity, así que sobrevive a
 *    cualquier cambio de pantalla y se ve también sobre el inicio de Google TV u otras apps. No
 *    manda `onPause()` a lo que hay debajo: el canal sigue reproduciéndose.
 *  - Si no (móvil, o TV sin el permiso): un diálogo sin oscurecer sobre la pantalla de Trama que
 *    está a la vista, que SE MUDA a la nueva pantalla en cuanto otra se pone delante. Android
 *    reanuda la pantalla nueva antes de parar la vieja, así que la mudanza se hace en el
 *    `onResume` de la nueva (antes se esperaba al `onStop` de la vieja y ya no había ningún
 *    `onResume` que lo recogiera: el aviso se quedaba en Inicio).
 *
 * Cada tarjeta ([Card]) vuelve a pintarse desde cero en cada mudanza ([Card.bind]), así que su
 * estado (cuentas atrás...) debe vivir en la propia tarjeta, no en la vista.
 */
@SuppressLint("StaticFieldLeak") // appContext es el de la aplicación; las Activity se guardan con WeakReference.
object FloatingCardHost {

    private const val TAG = "FloatingCard"

    /** Lo que devuelve una tarjeta al pintarse: cómo pararla y qué hace BACK. */
    interface Binding {
        fun stop()
        fun onBack()
    }

    abstract class Card(val key: String) {
        abstract val layoutRes: Int

        /** `Gravity` de la ventana (la vista ocupa todo el ancho; la tarjeta se coloca dentro). */
        abstract val gravity: Int

        /** Rellena [view] y arranca su lógica. [close] la retira del todo (= [dismiss]). */
        abstract fun bind(view: View, close: () -> Unit): Binding

        /**
         * Solo tarjetas con `Gravity.BOTTOM`: separación de la ventana respecto al borde inferior
         * cuando la parte baja de la pantalla está ocupada ([obstructionPx], p. ej. la barra del
         * reproductor). 0 = posición normal.
         */
        open fun bottomOffset(context: Context, obstructionPx: Int): Int = obstructionPx
    }

    private class Shown(
        val card: Card,
        val binding: Binding,
        val overlayView: View?,
        val overlayParams: WindowManager.LayoutParams?,
        val dialog: Dialog?,
        val host: WeakReference<Activity>?
    ) {
        var offsetAnimator: ValueAnimator? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val active = LinkedHashMap<String, Card>()
    private val shown = HashMap<String, Shown>()
    private var appContext: Context? = null
    private var television = false
    private var hostFilter: (Activity) -> Boolean = { true }
    private var resumed: WeakReference<Activity>? = null

    fun install(application: Application, television: Boolean, hostFilter: (Activity) -> Boolean) {
        appContext = application.applicationContext
        this.television = television
        this.hostFilter = hostFilter
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumed = WeakReference(activity)
                if (!canHost(activity)) return
                // post: deja que la pantalla termine de colocarse (y de pedir su foco) antes.
                mainHandler.post { moveDialogsTo(activity) }
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumed?.get() === activity) resumed = null
            }

            override fun onActivityStopped(activity: Activity) = hideDialogsOn(activity)
            override fun onActivityDestroyed(activity: Activity) = hideDialogsOn(activity)
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    fun isShowing(key: String): Boolean = key in active

    /** Enseña (o vuelve a pintar) la tarjeta. Una por clave: la nueva sustituye a la anterior. */
    fun show(card: Card) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show(card) }
            return
        }
        hide(card.key)
        active[card.key] = card
        render(card)
    }

    /** Retira la tarjeta del todo (no queda pendiente de ninguna pantalla). */
    fun dismiss(key: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dismiss(key) }
            return
        }
        active.remove(key)
        hide(key)
    }

    // ------------------------------------------------------------------ pintar

    private fun render(card: Card) {
        if (useOverlay() && showAsOverlay(card)) return
        val host = resumed?.get()?.takeIf(::canHost)
        if (host == null) {
            TramaLog.d(TAG, "${card.key}: sin pantalla de Trama a la vista; saldrá en la siguiente")
            return
        }
        showAsDialog(card, host)
    }

    private fun useOverlay(): Boolean {
        val context = appContext ?: return false
        return television && Settings.canDrawOverlays(context)
    }

    private fun showAsOverlay(card: Card): Boolean {
        val context = appContext ?: return false
        val windowManager = context.getSystemService(WindowManager::class.java) ?: return false
        val themed = ContextThemeWrapper(context, R.style.Theme_Trama_TV)
        lateinit var binding: Binding
        val frame = BackKeyFrame(themed) { binding.onBack() }
        LayoutInflater.from(themed).inflate(card.layoutRes, frame, true)
        binding = card.bind(frame) { dismiss(card.key) }
        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = card.gravity
            y = targetOffset(card)
        }
        return runCatching { windowManager.addView(frame, params) }
            .onSuccess {
                shown[card.key] = Shown(card, binding, frame, params, null, null)
                TramaLog.d(TAG, "${card.key}: ventana flotante propia (sobre cualquier pantalla)")
            }
            .onFailure {
                binding.stop()
                TramaLog.w(TAG, "${card.key}: no se pudo crear la ventana flotante; se usa un diálogo", it)
            }
            .isSuccess
    }

    private fun showAsDialog(card: Card, host: Activity) {
        val dialog = Dialog(host, R.style.Theme_Trama_TV_ReminderBannerDialog)
        val content = LayoutInflater.from(dialog.context).inflate(card.layoutRes, null)
        dialog.setContentView(content)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(card.gravity)
            attributes = attributes.apply { y = targetOffset(card) }
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        val binding = card.bind(content) { dismiss(card.key) }
        dialog.setOnCancelListener { binding.onBack() }
        runCatching { dialog.show() }
            .onSuccess { shown[card.key] = Shown(card, binding, null, null, dialog, WeakReference(host)) }
            .onFailure {
                binding.stop()
                TramaLog.w(TAG, "${card.key}: no se pudo mostrar", it)
            }
    }

    // ------------------------------------------------------------------ mudanzas y retirada

    /** Una pantalla de Trama se pone delante: los diálogos (no las ventanas propias) pasan a ella. */
    private fun moveDialogsTo(activity: Activity) {
        if (resumed?.get() !== activity || !canHost(activity)) return
        active.values.toList().forEach { card ->
            val current = shown[card.key]
            if (current?.overlayView != null) return@forEach
            if (current != null && current.host?.get() === activity) return@forEach
            hide(card.key)
            if (useOverlay() && showAsOverlay(card)) return@forEach
            showAsDialog(card, activity)
        }
    }

    /** La pantalla que tenía el diálogo deja de verse: el aviso queda pendiente de la siguiente. */
    private fun hideDialogsOn(activity: Activity) {
        shown.values.filter { it.dialog != null && it.host?.get() === activity }
            .map { it.card.key }
            .forEach(::hide)
    }

    private fun hide(key: String) {
        val current = shown.remove(key) ?: return
        current.offsetAnimator?.cancel()
        current.binding.stop()
        current.dialog?.let { dialog ->
            dialog.setOnCancelListener(null)
            runCatching { dialog.dismiss() }
        }
        current.overlayView?.let { view ->
            runCatching { appContext?.getSystemService(WindowManager::class.java)?.removeView(view) }
        }
    }

    // ------------------------------------------------------------------ parte baja ocupada

    /** Alto (px desde el borde inferior) que ocupa cada dueño; manda el mayor. */
    private val bottomObstructions = HashMap<Any, Int>()

    /**
     * [owner] ocupa [px] de la parte baja de la pantalla (0 = nada): p. ej. la barra de controles
     * del reproductor. Las tarjetas inferiores se colocan justo encima mientras dure y vuelven a su
     * sitio al liberarse. Cada dueño debe poner 0 al dejar de verse.
     */
    fun setBottomObstruction(owner: Any, px: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setBottomObstruction(owner, px) }
            return
        }
        val changed = if (px > 0) bottomObstructions.put(owner, px) != px else bottomObstructions.remove(owner) != null
        if (!changed) return
        shown.values.forEach(::animateToTargetOffset)
    }

    private fun currentBottomObstruction(): Int = bottomObstructions.values.maxOrNull() ?: 0

    private fun isBottomCard(card: Card): Boolean =
        card.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM

    private fun targetOffset(card: Card): Int {
        val context = appContext ?: return 0
        if (!isBottomCard(card)) return 0
        val obstruction = currentBottomObstruction()
        return if (obstruction > 0) card.bottomOffset(context, obstruction).coerceAtLeast(0) else 0
    }

    /** Desplazamiento suave (la ventana entera, sin recortar la tarjeta) hasta su posición. */
    private fun animateToTargetOffset(entry: Shown) {
        if (!isBottomCard(entry.card)) return
        val from = currentOffset(entry) ?: return
        val to = targetOffset(entry.card)
        entry.offsetAnimator?.cancel()
        if (from == to) return
        entry.offsetAnimator = ValueAnimator.ofInt(from, to).apply {
            duration = OFFSET_ANIMATION_MS
            addUpdateListener { setOffset(entry, it.animatedValue as Int) }
            start()
        }
    }

    private fun currentOffset(entry: Shown): Int? =
        entry.overlayParams?.y ?: entry.dialog?.window?.attributes?.y

    private fun setOffset(entry: Shown, y: Int) {
        val params = entry.overlayParams
        val view = entry.overlayView
        if (params != null && view != null) {
            if (!view.isAttachedToWindow) return
            params.y = y
            runCatching { appContext?.getSystemService(WindowManager::class.java)?.updateViewLayout(view, params) }
            return
        }
        val window = entry.dialog?.window ?: return
        window.attributes = window.attributes.apply { this.y = y }
    }

    private const val OFFSET_ANIMATION_MS = 180L

    private fun canHost(activity: Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed && hostFilter(activity)

    /** BACK en la ventana propia: no hay Activity que lo reciba, lo atiende la propia vista. */
    private class BackKeyFrame(context: Context, private val onBack: () -> Unit) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }
}
