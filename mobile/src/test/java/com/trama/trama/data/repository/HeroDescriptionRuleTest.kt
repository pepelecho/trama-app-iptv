package com.trama.trama.data.repository

import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.home.model.HomeCarouselItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regla del hero: "un contenido sin descripción no puede ser elegido si existe al menos otro
 * elegible con descripción". Cubre los 6 casos de aceptación de la petición.
 */
class HeroDescriptionRuleTest {

    private fun item(id: String, description: String) = HomeCarouselItem(
        title = "Título $id",
        description = description,
        imageUrl = "https://img/$id.jpg",
        itemId = id,
        kind = CatalogKind.MOVIES
    )

    // ---- isValidDescription: caso 6 (null / "" / "   " / trim vacío) ----

    @Test
    fun `descripcion null vacia o solo espacios no es valida`() {
        assertFalse(HeroDescriptionRule.isValidDescription(null))
        assertFalse(HeroDescriptionRule.isValidDescription(""))
        assertFalse(HeroDescriptionRule.isValidDescription("   "))
        assertFalse(HeroDescriptionRule.isValidDescription("\t \n"))
        assertTrue(HeroDescriptionRule.isValidDescription("Una sinopsis real."))
        assertTrue(HeroDescriptionRule.isValidDescription("  algo con espacios alrededor  "))
    }

    // ---- caso 1: hay con y sin descripción -> nunca uno sin descripción ----

    @Test
    fun `caso 1 - descarta los que no tienen descripcion cuando existen con descripcion`() {
        val result = HeroDescriptionRule.preferItemsWithDescription(
            listOf(
                item("A", ""),
                item("B", "   "),
                item("C", "Con descripción."),
                item("D", "Otra descripción."),
            )
        )
        assertEquals(listOf("C", "D"), result.map { it.itemId })
    }

    // ---- caso 2: solo hay sin descripción -> se devuelven todos (excepción) ----

    @Test
    fun `caso 2 - si ninguno tiene descripcion se conservan todos`() {
        val all = listOf(item("A", ""), item("B", "   "), item("C", ""))
        val result = HeroDescriptionRule.preferItemsWithDescription(all)
        assertEquals(listOf("A", "B", "C"), result.map { it.itemId })
    }

    // ---- caso 3: las novedades tienen descripción -> conservan su prioridad/orden ----

    @Test
    fun `caso 3 - no reordena cuando todos tienen descripcion`() {
        val ordered = listOf(
            item("novedad1", "d1"),
            item("novedad2", "d2"),
            item("antigua", "d3"),
        )
        val result = HeroDescriptionRule.preferItemsWithDescription(ordered)
        assertEquals(listOf("novedad1", "novedad2", "antigua"), result.map { it.itemId })
    }

    // ---- caso 4: novedades sin descripción, antigua con descripción -> se elige la antigua ----

    @Test
    fun `caso 4 - se queda con contenido con descripcion aunque no sea novedad`() {
        val result = HeroDescriptionRule.preferItemsWithDescription(
            listOf(
                item("novedadA", ""),
                item("novedadB", ""),
                item("antiguaC", "Sinopsis de una peli antigua."),
            )
        )
        assertEquals(listOf("antiguaC"), result.map { it.itemId })
    }

    // ---- caso 5: varios con descripción -> se mantiene el orden/aleatoriedad de arriba ----

    @Test
    fun `caso 5 - preserva el orden relativo entre los que tienen descripcion`() {
        val shuffledUpstream = listOf(
            item("X", "dx"),
            item("sinDesc", ""),
            item("Y", "dy"),
            item("Z", "dz"),
        )
        val result = HeroDescriptionRule.preferItemsWithDescription(shuffledUpstream)
        assertEquals(listOf("X", "Y", "Z"), result.map { it.itemId })
    }

    // ---- narrowToDescribed: lo que usa pickRandom para acotar el sorteo ----

    @Test
    fun `narrowToDescribed restringe a los que tienen sinopsis si existen`() {
        val candidates = listOf("a" to "", "b" to "plot", "c" to "  ", "d" to "otro plot")
        val narrowed = HeroDescriptionRule.narrowToDescribed(candidates) { it.second.isNotBlank() }
        assertEquals(listOf("b", "d"), narrowed.map { it.first })
    }

    @Test
    fun `narrowToDescribed devuelve todos si ninguno tiene sinopsis (sin lista vacia)`() {
        val candidates = listOf("a" to "", "b" to "   ", "c" to "")
        val narrowed = HeroDescriptionRule.narrowToDescribed(candidates) { it.second.isNotBlank() }
        assertEquals(listOf("a", "b", "c"), narrowed.map { it.first })
    }

    @Test
    fun `preferItemsWithDescription con lista vacia devuelve lista vacia`() {
        assertTrue(HeroDescriptionRule.preferItemsWithDescription(emptyList()).isEmpty())
    }
}
