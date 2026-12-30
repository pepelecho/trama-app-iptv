package com.trama.trama.ui.player

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.trama.trama.core.util.TramaLog

/**
 * Retiene el último fotograma durante un zap live para ocultar el negro
 * que LibVLC deja al cambiar Media. No retrasa la reproducción.
 */
class PlayerZapFrameHold(
    private val overlay: ImageView,
    private val videoHost: ViewGroup
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var cachedFrame: Bitmap? = null
    private var holding = false
    private var cacheGeneration = 0

    private val cacheRunnable = object : Runnable {
        override fun run() {
            if (holding) return
            captureIntoCache()
            mainHandler.postDelayed(this, CACHE_INTERVAL_MS)
        }
    }

    fun startCaching() {
        mainHandler.removeCallbacks(cacheRunnable)
        // Capturar inmediatamente al empezar, para tener frame reciente
        mainHandler.post { captureIntoCache() }
        // Y luego cada intervalo para mantener caché actualizado
        mainHandler.postDelayed(cacheRunnable, CACHE_INTERVAL_MS)
    }

    fun stopCaching() {
        mainHandler.removeCallbacks(cacheRunnable)
    }

    /** Capturar frame inmediatamente después de VOUT (último frame del canal actual). */
    fun captureFrameNow() {
        mainHandler.post { captureIntoCache() }
    }

    /** Muestra el último frame conocido y sigue el play sin esperar. */
    fun holdLastFrame() {
        holding = true
        val frame = cachedFrame
        if (frame != null && !frame.isRecycled) {
            overlay.setImageBitmap(frame)
            overlay.visibility = View.VISIBLE
            TramaLog.d(TAG, "holdLastFrame: using cached frame ${frame.width}x${frame.height}")
        } else {
            // Intento síncrono con TextureView; SurfaceView queda a PixelCopy async.
            val texture = findTextureView(videoHost)
            val sync = runCatching { texture?.bitmap }.getOrNull()
            if (sync != null && !sync.isRecycled) {
                cachedFrame = sync
                overlay.setImageBitmap(sync)
                overlay.visibility = View.VISIBLE
                TramaLog.d(TAG, "holdLastFrame: TextureView snapshot ${sync.width}x${sync.height}")
            } else {
                TramaLog.d(TAG, "holdLastFrame: no cache yet; requesting PixelCopy")
                captureIntoCache(showIfHolding = true)
            }
        }
    }

    fun releaseHold() {
        if (!holding && overlay.visibility != View.VISIBLE) return
        holding = false
        overlay.visibility = View.GONE
        overlay.setImageBitmap(null)  // Limpiar bitmap explícitamente
        overlay.setImageDrawable(null)
        // Tras el nuevo Vout, refrescar caché para el siguiente zap.
        mainHandler.post { captureIntoCache() }
    }

    fun release() {
        stopCaching()
        holding = false
        overlay.visibility = View.GONE
        overlay.setImageDrawable(null)
        cachedFrame?.recycle()
        cachedFrame = null
    }

    private fun captureIntoCache(showIfHolding: Boolean = false) {
        val texture = findTextureView(videoHost)
        if (texture != null) {
            val bitmap = runCatching { texture.bitmap }.getOrNull()
            if (bitmap != null && !bitmap.isRecycled) {
                replaceCache(bitmap)
                if (showIfHolding && holding) {
                    overlay.setImageBitmap(bitmap)
                    overlay.visibility = View.VISIBLE
                }
            }
            return
        }

        val surface = findSurfaceView(videoHost) ?: return
        if (surface.width <= 0 || surface.height <= 0) return
        if (!surface.holder.surface.isValid) return

        val bitmap = createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
        val gen = ++cacheGeneration
        try {
            PixelCopy.request(surface, bitmap, { result ->
                if (gen != cacheGeneration) {
                    bitmap.recycle()
                    return@request
                }
                if (result == PixelCopy.SUCCESS) {
                    replaceCache(bitmap)
                    if (showIfHolding && holding) {
                        overlay.setImageBitmap(bitmap)
                        overlay.visibility = View.VISIBLE
                    }
                } else {
                    bitmap.recycle()
                }
            }, mainHandler)
        } catch (_: Exception) {
            bitmap.recycle()
        }
    }

    private fun replaceCache(bitmap: Bitmap) {
        val previous = cachedFrame
        cachedFrame = bitmap
        // No reciclar si sigue mostrado en el overlay.
        if (previous != null && previous !== bitmap && !holding) {
            previous.recycle()
        }
    }

    private fun findSurfaceView(root: View): SurfaceView? {
        if (root is SurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findSurfaceView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findTextureView(root: View): TextureView? {
        if (root is TextureView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findTextureView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    companion object {
        private const val TAG = "ZapFrameHold"
        private const val CACHE_INTERVAL_MS = 750L
    }
}
