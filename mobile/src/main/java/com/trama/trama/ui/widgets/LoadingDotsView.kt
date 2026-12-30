package com.trama.trama.ui.widgets

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import androidx.core.view.isVisible
import com.trama.trama.R

class LoadingDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val dotViews: List<View>
    private var animatorSet: AnimatorSet? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        visibility = GONE

        val dotSize = resources.getDimensionPixelSize(R.dimen.loading_dot_size)
        val dotGap = resources.getDimensionPixelSize(R.dimen.loading_dot_gap)

        dotViews = List(DOT_COUNT) { index ->
            View(context).apply {
                layoutParams = LayoutParams(dotSize, dotSize).apply {
                    if (index > 0) {
                        marginStart = dotGap
                    }
                }
                alpha = MIN_ALPHA
                setBackgroundResource(R.drawable.loading_dot_shape)
            }.also(::addView)
        }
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
        if (animatorSet?.isRunning == true) return

        val animators = dotViews.mapIndexed { index, dot ->
            ObjectAnimator.ofFloat(dot, ALPHA, MIN_ALPHA, MAX_ALPHA).apply {
                duration = ANIMATION_DURATION_MS
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                startDelay = index * STAGGER_MS
                interpolator = AccelerateDecelerateInterpolator()
            }
        }

        animatorSet = AnimatorSet().apply {
            playTogether(animators)
            start()
        }
    }

    fun ensureAnimationRunning() {
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            return
        }
        if (animatorSet?.isRunning != true && isAttachedToWindow) {
            startAnimation()
        }
    }

    private fun stopAnimation() {
        animatorSet?.cancel()
        animatorSet = null
        dotViews.forEach { it.alpha = MIN_ALPHA }
    }

    companion object {
        private const val DOT_COUNT = 3
        private const val MIN_ALPHA = 0.25f
        private const val MAX_ALPHA = 1f
        private const val ANIMATION_DURATION_MS = 450L
        private const val STAGGER_MS = 150L
    }
}
