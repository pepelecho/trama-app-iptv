package com.trama.trama.ui.androidtv.menu

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import kotlin.math.ceil

/**
 * Efecto «cristal esmerilado» tras el menú lateral abierto.
 *
 * Android no ofrece un desenfoque de fondo para vistas normales, así que se desenfoca el propio
 * contenedor de contenido (el que queda debajo del rail) con un [RenderEffect] y se mezcla con el
 * original usando una máscara: desenfoque total en el borde izquierdo que se funde hacia
 * transparente en [FADE_WIDTH_DP], sin borde ni línea. Un hueco opcional deja sin desenfocar el
 * logo (que se dibuja nítido encima, ver TvMainActivity).
 *
 * Requiere Android 12 (API 31); en versiones anteriores no hace nada y el menú conserva solo su
 * degradado oscuro.
 */
object TvMenuBackdropBlur {

    private const val BLUR_RADIUS_DP = 20f
    private const val FADE_WIDTH_DP = 330f
    private const val MASK_SCALE = 0.25f
    private const val HOLE_PADDING_DP = 8f
    private const val FROST_VEIL_COLOR = 0x00000000
    private const val MASK_STOPS = 24
    private const val MASK_PLATEAU = 0.4545f

    // Misma curva de antes (meseta interior y cola smootherstep), muestreada con 25 paradas en
    // vez de 7: con pocas paradas lineales se notaban quiebros en el borde exterior del cristal.
    private val MASK_POSITIONS = FloatArray(MASK_STOPS + 1) { it / MASK_STOPS.toFloat() }
    private val MASK_COLORS = IntArray(MASK_STOPS + 1) { i ->
        val x = ((MASK_POSITIONS[i] - MASK_PLATEAU) / (1f - MASK_PLATEAU)).coerceIn(0f, 1f)
        val alpha = 1f - x * x * x * (x * (x * 6f - 15f) + 10f)
        ((alpha * 255f).toInt().coerceIn(0, 255)) shl 24
    }

    /** Máscara reutilizada mientras no cambie el tamaño: el fundido de salida vuelve a aplicar el
     *  efecto en cada fotograma con otra opacidad y no debe repintar el bitmap. */
    private var cachedMask: Bitmap? = null
    private var cachedKey: Long = 0L

    /**
     * [progress] 1 = cristal completo, 0 = sin efecto; los valores intermedios escalan la opacidad
     * de la máscara (fundido de salida). [holeRect] en coordenadas de pantalla (donde el
     * contenido NO debe desenfocarse).
     */
    fun apply(target: View, progress: Float, holeRect: Rect? = null, logoOnly: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        target.setRenderEffect(
            if (progress > 0.001f) build(target, holeRect, progress.coerceAtMost(1f), logoOnly) else null
        )
    }

    /** Altura (dp) de la zona del logo a plena opacidad y de su fundido vertical (modo [apply] logoOnly). */
    const val LOGO_ZONE_PLATEAU_DP = 74f
    const val LOGO_ZONE_FADE_DP = 70f

    private fun build(target: View, holeRect: Rect?, progress: Float, logoOnly: Boolean): RenderEffect? {
        val width = target.width
        val height = target.height
        if (width <= 0 || height <= 0) return null
        val density = target.resources.displayMetrics.density

        val key = (width.toLong() shl 40) xor (height.toLong() shl 20) xor (holeRect?.hashCode()?.toLong() ?: 0L) xor
            (if (logoOnly) 1L else 0L)
        val mask = cachedMask?.takeIf { cachedKey == key } ?: drawMask(width, height, density, holeRect, logoOnly).also {
            cachedMask = it
            cachedKey = key
        }
        val maskShader = BitmapShader(mask, Shader.TileMode.DECAL, Shader.TileMode.DECAL).apply {
            setLocalMatrix(Matrix().apply { setScale(1f / MASK_SCALE, 1f / MASK_SCALE) })
        }

        val radius = BLUR_RADIUS_DP * density
        val blurred = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        var maskEffect = RenderEffect.createShaderEffect(maskShader)
        if (progress < 0.999f) {
            val scaleAlpha = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, progress, 0f
            )))
            maskEffect = RenderEffect.createColorFilterEffect(scaleAlpha, maskEffect)
        }
        // Velo blanco muy tenue sobre el desenfoque: da el aspecto lechoso del cristal esmerilado.
        val veilShader = LinearGradient(
            0f, 0f, 1f, 0f, FROST_VEIL_COLOR, FROST_VEIL_COLOR, Shader.TileMode.CLAMP
        )
        val frosted = RenderEffect.createBlendModeEffect(
            blurred, RenderEffect.createShaderEffect(veilShader), BlendMode.SRC_OVER
        )
        val maskedBlur = RenderEffect.createBlendModeEffect(maskEffect, frosted, BlendMode.SRC_IN)
        val original = RenderEffect.createOffsetEffect(0f, 0f)
        return RenderEffect.createBlendModeEffect(original, maskedBlur, BlendMode.SRC_OVER)
    }

    private fun drawMask(width: Int, height: Int, density: Float, holeRect: Rect?, logoOnly: Boolean): Bitmap {
        val maskWidth = ceil(FADE_WIDTH_DP * density * MASK_SCALE).toInt().coerceAtLeast(1)
        val maskHeight = ceil(height * MASK_SCALE).toInt().coerceAtLeast(1)
        val mask = Bitmap.createBitmap(maskWidth, maskHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(mask)
        val gradient = Paint().apply {
            isDither = true
            shader = LinearGradient(
                0f, 0f, maskWidth.toFloat(), 0f,
                // Tramo interior (0..150dp) intacto; cola exterior con curva suave (smootherstep).
                MASK_COLORS, MASK_POSITIONS,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, maskWidth.toFloat(), maskHeight.toFloat(), gradient)
        if (logoOnly) {
            // Solo la zona del logo: recorta con un fundido vertical (opaco arriba, transparente abajo).
            val top = LOGO_ZONE_PLATEAU_DP * density * MASK_SCALE
            val bottom = (LOGO_ZONE_PLATEAU_DP + LOGO_ZONE_FADE_DP) * density * MASK_SCALE
            val vertical = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                shader = LinearGradient(
                    0f, 0f, 0f, bottom,
                    intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
                    floatArrayOf(0f, top / bottom, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, maskWidth.toFloat(), maskHeight.toFloat(), vertical)
        }
        if (holeRect != null) {
            val pad = HOLE_PADDING_DP * density
            val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            canvas.drawRect(
                (holeRect.left - pad) * MASK_SCALE,
                (holeRect.top - pad) * MASK_SCALE,
                (holeRect.right + pad) * MASK_SCALE,
                (holeRect.bottom + pad) * MASK_SCALE,
                clear
            )
        }
        return mask
    }
}
