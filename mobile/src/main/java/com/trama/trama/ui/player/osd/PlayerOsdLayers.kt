package com.trama.trama.ui.player.osd

import android.view.View
import androidx.core.view.isVisible

/**
 * Mantiene el orden de capas del OSD: el scrim siempre debajo de los controles interactivos.
 */
object PlayerOsdLayers {

    fun layerBottomBar(scrim: View, osdBottom: View) {
        scrim.isVisible = true
        osdBottom.isVisible = true
        scrim.bringToFront()
        osdBottom.bringToFront()
    }

    fun layerTrackMenu(scrim: View, trackMenu: View) {
        scrim.bringToFront()
        trackMenu.bringToFront()
    }

    fun layerInfoPanel(scrim: View, infoPanel: View) {
        scrim.bringToFront()
        infoPanel.bringToFront()
    }

    fun layerFloatingPanel(scrim: View, panel: View) {
        scrim.isVisible = true
        panel.isVisible = true
        scrim.bringToFront()
        panel.bringToFront()
    }

    fun layerSidePanelRight(scrim: View, sidePanel: View, osdBottom: View? = null) {
        scrim.isVisible = true
        sidePanel.isVisible = true
        scrim.bringToFront()
        osdBottom?.let {
            it.isVisible = true
            it.bringToFront()
        }
        sidePanel.bringToFront()
    }
}
