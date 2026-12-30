package com.trama.trama.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class RotationZonesTest {

    @Test
    fun upright_phone_is_portrait_zone() {
        assertEquals(RotationZones.PORTRAIT, RotationZones.zoneFor(0f, 9.8f, 0f))
    }

    @Test
    fun phone_turned_left_or_right_is_landscape_zone() {
        assertEquals(RotationZones.LANDSCAPE, RotationZones.zoneFor(9.8f, 0f, 0f))
        assertEquals(RotationZones.LANDSCAPE, RotationZones.zoneFor(-9.8f, 0f, 0f))
    }

    @Test
    fun phone_lying_flat_is_ignored() {
        assertEquals(RotationZones.NONE, RotationZones.zoneFor(0.5f, 0.5f, 9.8f))
    }

    @Test
    fun diagonal_between_zones_is_ignored() {
        // ~45 grados: ni vertical ni horizontal
        assertEquals(RotationZones.NONE, RotationZones.zoneFor(6.9f, 6.9f, 0f))
    }

    @Test
    fun portrait_zone_tolerates_thirty_degrees() {
        val rad = Math.toRadians(28.0)
        val x = (9.8 * Math.sin(rad)).toFloat()
        val y = (9.8 * Math.cos(rad)).toFloat()
        assertEquals(RotationZones.PORTRAIT, RotationZones.zoneFor(x, y, 0f))
    }
}
