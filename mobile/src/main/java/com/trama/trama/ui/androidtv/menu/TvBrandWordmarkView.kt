package com.trama.trama.ui.androidtv.menu

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.PathParser
import com.trama.trama.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Logo de marca animado: «Tr.» <-> «Trama.». Es el logo completo (curvas de `logo_completo`) con
 * «ama» oculto y el punto sobre la «r», en la posición exacta del monograma. Al escribir, cada
 * letra («a», «m», «a») aparece por turno con un barrido de borde difuminado de izquierda a
 * derecha y el punto viaja en arco hasta su sitio final; al borrar se hace a la inversa.
 * [progress] 0 = «Tr.», 1 = «Trama.».
 *
 * La «r» y la «a» se solapan en horizontal (el brazo de la «r» llega más a la derecha que el
 * arranque de la parte baja de la «a»), por eso «Tr» se recorta con una forma y no con una recta.
 */
class TvBrandWordmarkView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val letters = ArrayList<Pair<Path, Paint>>()
    private val dotPath: Path
    private val dotPaint: Paint
    private val animator = ValueAnimator()

    /** Zona de «Tr»: contorno que deja pasar la «r» entera y nada de la «a». */
    private val trClip = Path().apply {
        moveTo(0f, -60f); lineTo(820f, -60f); lineTo(820f, 370f)
        lineTo(700f, 370f); lineTo(700f, 700f); lineTo(0f, 700f); close()
    }

    /** Todo lo que queda fuera de [trClip]: es lo que se revela con el barrido. */
    private val outsideClip = Path().apply {
        addRect(-100f, -100f, 2700f, 800f, Path.Direction.CW)
        op(trClip, Path.Op.DIFFERENCE)
    }
    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val layerBounds = RectF(-100f, -100f, 2700f, 800f)

    var progress: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    init {
        val data = resources.getStringArray(R.array.brand_wordmark_paths)
        val colors = resources.getStringArray(R.array.brand_wordmark_colors)
        fun paint(i: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(colors[i]) }
        for (i in 0 until data.size - 1) letters += PathParser.createPathFromPathData(data[i]) to paint(i)
        dotPath = PathParser.createPathFromPathData(data.last())
        dotPaint = paint(data.size - 1)
    }

    /** Anima hacia [target] (0 o 1); retoma desde el progreso actual si ya había una en curso. */
    fun animateTo(target: Float, durationMs: Long) {
        animator.cancel()
        if (progress == target) return
        animator.setFloatValues(progress, target)
        animator.duration = (durationMs * abs(target - progress)).toLong().coerceAtLeast(120L)
        animator.interpolator = LinearInterpolator()
        animator.removeAllUpdateListeners()
        animator.addUpdateListener { progress = it.animatedValue as Float }
        animator.start()
    }

    fun snapTo(target: Float) {
        animator.cancel()
        progress = target
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, ((VP_H + HEAD) * w / VP_W).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val s = width / VP_W
        val p = progress

        // Barrido de la letra en curso: borde que avanza y se difumina a mitad de camino.
        var edge = LETTER_START[0]
        var feather = 0f
        for (i in 0 until 3) {
            val t = ((p - i * STEP) / (STEP * STEP_ACTIVE)).coerceIn(0f, 1f)
            if (t > 0f) {
                edge = LETTER_START[i] + (LETTER_END[i] - LETTER_START[i]) * (0.5f - 0.5f * cos(PI * t).toFloat())
                feather = FEATHER * sin(PI * t).toFloat().pow(1.2f)
            }
            if (t < 1f) break
        }

        // El punto llega a su sitio justo cuando termina la última letra (no antes).
        val q = (p / (STEP * 3f)).coerceIn(0f, 1f)
        val e = if (q < 0.5f) 4f * q * q * q else 1f - (-2f * q + 2f).pow(3) / 2f
        val dx = DOT_START_X + (DOT_END_X - DOT_START_X) * e
        val dy = DOT_START_Y + (DOT_END_Y - DOT_START_Y) * e - ARC * sin(PI * e).toFloat()

        canvas.save()
        canvas.scale(s, s)
        canvas.translate(0f, HEAD)

        // «Tr» siempre visible.
        canvas.save()
        canvas.clipPath(trClip)
        letters.forEach { (path, paint) -> canvas.drawPath(path, paint) }
        canvas.restore()

        // «ama» con el borde difuminado.
        if (edge > LETTER_START[0] || feather > 0f) {
            val layer = canvas.saveLayer(layerBounds, null)
            canvas.save()
            canvas.clipPath(outsideClip)
            letters.forEach { (path, paint) -> canvas.drawPath(path, paint) }
            canvas.restore()
            maskPaint.shader = LinearGradient(
                edge, 0f, edge + max(feather, 0.01f), 0f, Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
            canvas.drawRect(layerBounds, maskPaint)
            canvas.restoreToCount(layer)
        }

        canvas.translate(dx - DOT_END_X, dy - DOT_END_Y)
        canvas.drawPath(dotPath, dotPaint)
        canvas.restore()
    }

    private companion object {
        const val VP_W = 2599.4f
        const val VP_H = 626.6f
        /** Margen superior: el punto arranca por encima de la parte alta de la «T». */
        const val HEAD = 40f
        const val DOT_END_X = 2460f
        const val DOT_END_Y = 104f
        const val DOT_START_X = 504f    // borde izquierdo de la «r», como en el monograma
        const val DOT_START_Y = -5f
        const val ARC = 45f
        const val FEATHER = 105f
        const val STEP = 0.9f / 3f
        const val STEP_ACTIVE = 0.9f
        val LETTER_START = floatArrayOf(700f, 1210f, 1925f)
        val LETTER_END = floatArrayOf(1210f, 1925f, 2480f)
    }
}
