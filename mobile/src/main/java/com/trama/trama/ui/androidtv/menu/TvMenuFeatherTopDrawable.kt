package com.trama.trama.ui.androidtv.menu

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Dibuja [inner] solo en la zona del logo (franja superior): opaco hasta [plateauPx] y fundido a
 * transparente en los siguientes [fadePx], sin borde. Se usa mientras el fondo del menú se
 * desvanece al cerrarse: el resto del scrim desaparece y solo queda la zona del logo.
 */
class TvMenuFeatherTopDrawable(
    private val inner: Drawable,
    private val plateauPx: Float,
    private val fadePx: Float
) : Drawable() {

    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private var maskHeight = -1f

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        inner.bounds = bounds
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val save = canvas.saveLayer(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), null)
        inner.draw(canvas)
        if (maskHeight != b.top + plateauPx + fadePx) {
            maskHeight = b.top + plateauPx + fadePx
            maskPaint.shader = LinearGradient(
                0f, b.top.toFloat(), 0f, b.top + plateauPx + fadePx,
                intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
                floatArrayOf(0f, plateauPx / (plateauPx + fadePx), 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), maskPaint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {
        inner.alpha = alpha
        invalidateSelf()
    }

    override fun getAlpha(): Int = inner.alpha
    override fun setColorFilter(colorFilter: ColorFilter?) { inner.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
