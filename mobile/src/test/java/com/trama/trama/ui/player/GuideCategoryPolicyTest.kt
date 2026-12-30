package com.trama.trama.ui.player

import com.trama.trama.data.model.tv.TvGuideConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * E-01 (errores-pendientes): el GRUPO desde el que se veía el último canal debe sobrevivir a la
 * suspensión / reinicio cuando "Reproducir el último canal" abre el reproductor solo.
 *
 * Fallo real: ese arranque no pasaba el grupo al reproductor y este, al empezar a sonar el canal,
 * guardaba su valor por defecto ("Todos los canales"), borrando el grupo persistido.
 */
class GuideCategoryPolicyTest {

    private val ALL = TvGuideConstants.ALL_CHANNELS_ID

    // ------------------------------------------------------------------ qué grupo guarda el reproductor

    @Test
    fun `mientras la categoria inicial no se ha resuelto se guarda esa y no el valor por defecto`() {
        assertEquals("cine", GuideCategoryPolicy.toPersist(initialCategoryId = "cine", initialResolved = false, currentZapCategoryId = ALL))
    }

    @Test
    fun `resuelta la categoria inicial manda el grupo actual del zapeo`() {
        assertEquals("deportes", GuideCategoryPolicy.toPersist("cine", initialResolved = true, currentZapCategoryId = "deportes"))
    }

    @Test
    fun `sin categoria inicial se guarda el grupo actual`() {
        assertEquals(ALL, GuideCategoryPolicy.toPersist(null, initialResolved = false, currentZapCategoryId = ALL))
        assertEquals("cine", GuideCategoryPolicy.toPersist(null, initialResolved = false, currentZapCategoryId = "cine"))
    }

    @Test
    fun `una categoria inicial vacia se ignora`() {
        assertEquals(ALL, GuideCategoryPolicy.toPersist("  ", initialResolved = false, currentZapCategoryId = ALL))
    }

    // ------------------------------------------------------------------ qué grupo pasa el arranque automático

    @Test
    fun `el arranque automatico pasa el grupo guardado`() {
        assertEquals("cine", GuideCategoryPolicy.forAutoStart("cine"))
    }

    @Test
    fun `el arranque automatico no pasa Todos los canales ni vacio`() {
        assertNull(GuideCategoryPolicy.forAutoStart(ALL))
        assertNull(GuideCategoryPolicy.forAutoStart(null))
        assertNull(GuideCategoryPolicy.forAutoStart("  "))
    }
}
