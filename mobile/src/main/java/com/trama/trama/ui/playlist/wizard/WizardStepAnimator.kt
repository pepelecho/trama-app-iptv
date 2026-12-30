package com.trama.trama.ui.playlist.wizard

import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator

object WizardStepAnimator {

    private const val STEP_DURATION_MS = 320L

    fun animateContainerEntry(container: View, onEnd: (() -> Unit)? = null) {
        container.alpha = 0f
        container.translationY = 80f
        container.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(900)
            .setInterpolator(DecelerateInterpolator())
            .apply {
                if (onEnd != null) {
                    withEndAction(onEnd)
                }
            }
            .start()
    }

    fun transitionSteps(from: View?, to: View) {
        if (from === to) return

        from?.animate()?.cancel()
        to.animate().cancel()

        if (from == null) {
            to.alpha = 1f
            to.translationY = 0f
            to.visibility = View.VISIBLE
            return
        }

        to.visibility = View.GONE
        to.alpha = 0f
        to.translationY = 20f

        from.animate()
            .alpha(0f)
            .translationY(-20f)
            .setDuration(STEP_DURATION_MS)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                from.visibility = View.GONE
                from.alpha = 1f
                from.translationY = 0f

                to.visibility = View.VISIBLE
                to.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(STEP_DURATION_MS)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()
    }
}
