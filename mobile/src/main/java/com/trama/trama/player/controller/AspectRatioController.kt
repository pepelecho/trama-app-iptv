package com.trama.trama.player.controller

import com.trama.trama.player.core.PlayerEngine
import com.trama.trama.player.model.AspectRatioMode

class AspectRatioController(
    private val engine: PlayerEngine,
    initialMode: AspectRatioMode = AspectRatioMode.ORIGINAL
) {

    private var currentMode: AspectRatioMode = initialMode

    init {
        // Aplica ya el modo inicial (normalmente el guardado por el usuario, ver
        // PlayerManager.create) al motor -- sin esto, VlcEngine seguía arrancando siempre en
        // ORIGINAL hasta el primer setMode() manual, aunque aquí ya se guardara otro valor.
        engine.setAspectRatio(currentMode)
    }

    fun setMode(mode: AspectRatioMode) {
        currentMode = mode
        engine.setAspectRatio(mode)
    }

    fun getMode(): AspectRatioMode = currentMode
}
