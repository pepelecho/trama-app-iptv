package com.trama.trama.ui.player

import android.view.View
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.trama.trama.R
import kotlin.math.max

object PlayerInsetHelper {

    private const val OSD_BASE_PADDING_DP = 24

    fun apply(root: View) {
        val density = root.resources.displayMetrics.density
        val basePaddingPx = (OSD_BASE_PADDING_DP * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            val safeLeft = max(cutout.left, systemBars.left)
            val safeRight = max(cutout.right, systemBars.right)
            val safeBottom = max(cutout.bottom, systemBars.bottom)
            val safeTop = max(cutout.top, systemBars.top)

            view.findViewById<View>(R.id.osdBottomContainer)?.updatePadding(
                left = safeLeft + basePaddingPx,
                right = safeRight + basePaddingPx,
                bottom = safeBottom + basePaddingPx
            )

            view.findViewById<View>(R.id.channelPanelContainer)?.let { panel ->
                (panel.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    lp.topMargin = safeTop
                    lp.bottomMargin = safeBottom
                    lp.marginStart = safeLeft
                    panel.layoutParams = lp
                }
            }

            view.findViewById<View>(R.id.infoPanelContainer)?.let { panel ->
                (panel.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    lp.topMargin = safeTop
                    lp.bottomMargin = safeBottom
                    lp.marginEnd = safeRight
                    panel.layoutParams = lp
                }
            }

            view.findViewById<View>(R.id.programInfoPanelContainer)?.let { panel ->
                (panel.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    lp.topMargin = safeTop
                    lp.marginEnd = safeRight
                    panel.layoutParams = lp
                }
            }

            view.findViewById<View>(R.id.zapHint)?.let { hint ->
                (hint.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    lp.topMargin = safeTop + (48 * density).toInt()
                    hint.layoutParams = lp
                }
            }

            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}
