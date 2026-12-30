package com.trama.trama.ui.player

import android.view.View
import android.view.ViewStub
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import com.trama.trama.R

/**
 * CAMBIO 1 (auditoría "atasco en frío", 2026-09-15): [container]/[titleView]/[messageView]/
 * [imageView] ya NO se resuelven de forma eager en el constructor -- `activity_player.xml` ahora
 * declara este panel como `ViewStub` (`playbackErrorOverlayStub`, `inflatedId=playbackErrorOverlay`)
 * en vez de `<include>`, así que el árbol de vistas del error (94 líneas de XML) no se infla en
 * cada `setContentView()` si nunca hay un error de reproducción en la sesión. [ensureInflated] lo
 * infla la primera vez que de verdad hace falta (el primer [show]). `activity_vod_player.xml`
 * sigue usando `<include>` sin cambios -- [ensureInflated] cae de vuelta a buscar
 * `R.id.playbackErrorOverlay` directamente si no encuentra el stub, así que esta clase sirve para
 * ambos sin tocar el layout de VOD.
 */
class PlaybackErrorOverlay(private val root: View) {

    private var container: View? = null
    private var titleView: TextView? = null
    private var messageView: TextView? = null
    private var imageView: ImageView? = null

    val isVisible: Boolean
        get() = container?.isVisible == true

    private fun ensureInflated(): View {
        container?.let { return it }
        val stub = root.findViewById<ViewStub?>(R.id.playbackErrorOverlayStub)
        val inflated = stub?.inflate() ?: root.findViewById(R.id.playbackErrorOverlay)
        container = inflated
        titleView = inflated.findViewById(R.id.playbackErrorTitle)
        messageView = inflated.findViewById(R.id.playbackErrorMessage)
        imageView = inflated.findViewById(R.id.playbackErrorImage)
        return inflated
    }

    fun show(message: String) = show(root.context.getString(R.string.playback_error_title), message)

    /**
     * Misma ventana (imagen, tarjeta) con otro título: la usa el control parental como sustituto
     * del reproductor cuando el zap cae en un canal protegido sin autorización.
     */
    fun show(title: String, message: String, iconRes: Int = R.drawable.ic_popcorn_error) {
        ensureInflated()
        root.findViewById<View>(R.id.loadingIndicator)?.isVisible = false
        root.findViewById<View>(R.id.reconnectOverlay)?.isVisible = false
        titleView?.text = title
        val detail = message.trim()
        messageView?.text = detail
        val hasDetail = detail.isNotBlank()
        messageView?.isVisible = hasDetail
        root.findViewById<View>(R.id.playbackErrorDivider)?.isVisible = hasDetail
        imageView?.setImageResource(iconRes)
        container?.isVisible = true
    }

    fun hide() {
        // Si nunca se infló (nunca hubo un error), no hay nada que ocultar -- comportamiento
        // idéntico al anterior (container ya empezaba en visibility=gone).
        container?.isVisible = false
    }
}
