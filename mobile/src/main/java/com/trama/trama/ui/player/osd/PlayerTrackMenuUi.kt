package com.trama.trama.ui.player.osd

import android.view.View
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView

/**
 * Presentación del menú de pistas (audio, subtítulos, aspecto) por encima del OSD inferior.
 */
object PlayerTrackMenuUi {

    private const val TRACK_MENU_MAX_HEIGHT_SCREEN_FRACTION = 0.55f
    private const val TRACK_MENU_ITEM_HEIGHT_DP = 44f

    fun present(
        root: View,
        scrim: View,
        osdBottom: View,
        trackMenu: View,
        trackMenuList: RecyclerView,
        optionCount: Int
    ) {
        osdBottom.isVisible = false
        scrim.isVisible = true
        trackMenu.isVisible = true
        PlayerOsdLayers.layerTrackMenu(scrim, trackMenu)
        limitListHeight(root, trackMenuList, optionCount)
    }

    private fun limitListHeight(root: View, list: RecyclerView, optionCount: Int) {
        val density = root.resources.displayMetrics.density
        val maxByScreen = (root.resources.displayMetrics.heightPixels * TRACK_MENU_MAX_HEIGHT_SCREEN_FRACTION).toInt()
        val itemHeightPx = (TRACK_MENU_ITEM_HEIGHT_DP * density).toInt()
        val estimatedContent = optionCount.coerceAtLeast(1) * itemHeightPx
        val height = estimatedContent.coerceAtMost(maxByScreen).coerceAtLeast(itemHeightPx * 2)
        if (list.layoutParams.height != height) {
            list.layoutParams = list.layoutParams.apply { this.height = height }
        }
        list.requestLayout()
    }
}
