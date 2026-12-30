package com.trama.trama.data.epg

import com.trama.trama.data.local.entities.EpgSourceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Prueba directa (sin red, sin parser, sin Android) de que `cacheRetentionHours` ya no acota la
 * programación futura: solo debe fijar `minEndTimeMillis` (pasado), nunca `maxStartTimeMillis`
 * (futuro). Es la garantía más barata y rápida de ejecutar de todo el cambio de retención — no
 * depende de un dispositivo ni de la base de datos.
 */
class XmlTvParseOptionsForSourceTest {

    private fun source(cacheRetentionHours: Int) = EpgSourceEntity(
        id = 1L,
        playlistId = 1L,
        name = "Fuente de prueba",
        url = "https://example.com/epg.xml",
        cacheRetentionHours = cacheRetentionHours
    )

    @Test
    fun forSource_neverLimitsTheFuture_regardlessOfRetentionValue() {
        val now = 1_700_000_000_000L

        listOf(1, 24, 168, 720, 24 * 30).forEach { hours ->
            val options = XmlTvParseOptions.forSource(source(hours), nowMillis = now)
            assertNull(
                "cacheRetentionHours=$hours no debe fijar un tope de futuro",
                options.maxStartTimeMillis
            )
        }
    }

    @Test
    fun forSource_setsPastCutoffExactlyAtRetentionHours() {
        val now = 1_700_000_000_000L
        val retentionHours = 168 // 7 días
        val options = XmlTvParseOptions.forSource(source(retentionHours), nowMillis = now)

        val expectedCutoff = now - retentionHours * 3_600_000L
        assertEquals(expectedCutoff, options.minEndTimeMillis)
    }

    @Test
    fun forSource_reducingRetentionFrom7DaysTo1DayDoesNotShrinkFutureWindow() {
        val now = 1_700_000_000_000L

        val sevenDays = XmlTvParseOptions.forSource(source(168), nowMillis = now)
        val oneDay = XmlTvParseOptions.forSource(source(24), nowMillis = now)

        // El pasado sí se acorta al reducir la retención...
        assert(oneDay.minEndTimeMillis!! > sevenDays.minEndTimeMillis!!) {
            "El corte de pasado debería acercarse a 'ahora' al reducir la retención"
        }
        // ...pero el futuro sigue sin tope en ambos casos: no hay relación entre retención y
        // cuánta programación futura se acepta.
        assertNull(sevenDays.maxStartTimeMillis)
        assertNull(oneDay.maxStartTimeMillis)
    }

    @Test
    fun forSource_disabledRetention_isFullyUnrestricted() {
        val now = 1_700_000_000_000L
        val options = XmlTvParseOptions.forSource(source(0), nowMillis = now)

        assertNull(options.minEndTimeMillis)
        assertNull(options.maxStartTimeMillis)
        assertEquals(false, options.hasTimeWindow)
    }

    @Test
    fun isWithinWindow_acceptsFutureProgrammesArbitrarilyFarAhead() {
        val now = 1_700_000_000_000L
        val options = XmlTvParseOptions.forSource(source(168), nowMillis = now)

        val fourteenDaysAhead = now + 14L * 24 * 3_600_000L
        assert(
            options.isWithinWindow(
                start = fourteenDaysAhead,
                end = fourteenDaysAhead + 3_600_000L
            )
        ) { "Un programa a +14 días debe aceptarse aunque la retención sea de 7 días" }
    }
}
