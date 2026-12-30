package com.trama.trama.ui.components

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.view.isVisible
import com.trama.trama.R

class TramaLoadingDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val dots: List<View>
    private val animators = mutableListOf<ObjectAnimator>()
    private val bounceOffset: Float

    init {
        clipChildren = false
        clipToPadding = false
        bounceOffset = resources.getDimension(R.dimen.loading_dot_bounce)
        LayoutInflater.from(context).inflate(R.layout.view_trama_loading_dots, this, true)
        dots = listOf(
            findViewById(R.id.dot1),
            findViewById(R.id.dot2),
            findViewById(R.id.dot3)
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isVisible) {
            startAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun setVisibility(visibility: Int) {
        val wasVisible = isShown
        super.setVisibility(visibility)
        if (visibility == VISIBLE && !wasVisible) {
            startAnimation()
        } else if (visibility != VISIBLE && wasVisible) {
            stopAnimation()
        }
    }

    private fun startAnimation() {
        if (animators.isNotEmpty()) return
        dots.forEachIndexed { index, dot ->
            animators += createFloatAnimator(dot, index * 120L)
        }
        animators.forEach { it.start() }
    }

    private fun stopAnimation() {
        animators.forEach { it.cancel() }
        animators.clear()
        dots.forEach { dot ->
            dot.translationY = 0f
        }
    }

    private fun createFloatAnimator(dot: View, startDelay: Long): ObjectAnimator {
        return ObjectAnimator.ofPropertyValuesHolder(
            dot,
            PropertyValuesHolder.ofFloat(TRANSLATION_Y, 0f, -bounceOffset, 0f)
        ).apply {
            duration = 600L
            this.startDelay = startDelay
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.RESTART
            interpolator = AccelerateDecelerateInterpolator()
        }
    }
}
