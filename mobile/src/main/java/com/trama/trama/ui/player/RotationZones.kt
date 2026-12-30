package com.trama.trama.ui.player

/**
 * Zona de giro a partir del acelerómetro. Pura (sin Android) para poder probarla.
 * Vertical: +-30 grados; horizontal: 60..120 grados a cada lado; entre medias no cambia nada.
 * Casi plano (sobre una mesa) la dirección no es fiable y se ignora.
 */
object RotationZones {
    const val NONE = 0
    const val PORTRAIT = 1
    const val LANDSCAPE = 2

    fun zoneFor(x: Float, y: Float, z: Float): Int {
        val inPlane = x * x + y * y
        if (inPlane < 1.44f * z * z) return NONE
        var angle = Math.toDegrees(Math.atan2(x.toDouble(), y.toDouble())).toInt()
        if (angle < 0) angle += 360
        return when {
            angle <= 30 || angle >= 330 -> PORTRAIT
            angle in 60..120 || angle in 240..300 -> LANDSCAPE
            else -> NONE
        }
    }
}
