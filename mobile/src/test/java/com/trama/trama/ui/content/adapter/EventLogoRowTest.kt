package com.trama.trama.ui.content.adapter

import org.junit.Assert.assertEquals
import org.junit.Test

class EventLogoRowTest {

    // Cada caso fija los DOS anchos: la tarjeta se reutiliza y no puede heredar los de la anterior.
    @Test
    fun losAnchosDependenSoloDeLosLogosDeEsteEvento() {
        assertEquals(EventLogoRow(imagesDp = 231, namesDp = 341), EventLogoRow.of(logos = 0, screenDp = 411))
        assertEquals(EventLogoRow(imagesDp = 63, namesDp = 255), EventLogoRow.of(logos = 1, screenDp = 411))
        assertEquals(EventLogoRow(imagesDp = 231, namesDp = 97), EventLogoRow.of(logos = 2, screenDp = 411))
        assertEquals(EventLogoRow(imagesDp = 231, namesDp = 97), EventLogoRow.of(logos = 4, screenDp = 411))
    }
}
