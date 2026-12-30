package com.trama.trama.data.repository

import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.ContentType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Trama (H1): prueba [pageAllChannels] en aislamiento, sin Room -- la función es pura, se le
 * inyecta un [TvGuideCategoryChannelFetcher] en memoria que cuenta cuántas veces se le pide cada
 * categoría. Dos cosas hay que demostrar, tal como pidió el usuario:
 *
 * 1) Una página profunda NO reescanea desde el principio: el coste de pedir la página N es
 *    independiente de N (no crece con la profundidad), a diferencia del recorrido O(n²) que tenía
 *    `streamHomeChannelEntries` (offset=0 en cada llamada).
 * 2) El orden final de recorrer TODO el catálogo página a página con el cursor es EXACTAMENTE
 *    igual, canal a canal, que recorrerlo de una sola vez sin paginar -- la paginación no debe
 *    alterar el orden observable.
 */
class TvGuideAllChannelsPagerTest {

    private fun item(name: String, listOrder: Int, streamId: String) = AnalyzedItem(
        name = name,
        type = ContentType.LIVE,
        streamId = streamId,
        listOrder = listOrder
    )

    /** Fetcher en memoria que cuenta las llamadas por (playlistId, categoryIndex-como-filterIds). */
    private class CountingFetcher(
        private val rowsByCategory: Map<Pair<Long, List<String>>, List<TvGuideChannelRow>>
    ) : TvGuideCategoryChannelFetcher {
        val callCount = mutableMapOf<Pair<Long, List<String>>, Int>()

        override suspend fun fetch(
            playlistId: Long,
            categoryFilterIds: List<String>,
            afterListOrder: Int,
            afterRowId: Long,
            limit: Int
        ): List<TvGuideChannelRow> {
            val key = playlistId to categoryFilterIds
            callCount[key] = (callCount[key] ?: 0) + 1
            val allRows = rowsByCategory[key].orEmpty()
            return allRows
                .filter { it.listOrder > afterListOrder || (it.listOrder == afterListOrder && it.rowId > afterRowId) }
                .sortedWith(compareBy({ it.listOrder }, { it.rowId }))
                .take(limit)
        }
    }

    /** Construye un catálogo de una sola playlist/categoría con [count] canales, listOrder 0..count-1. */
    private fun buildSingleCategoryCatalog(count: Int): Pair<List<TvGuidePlaylistPlan>, CountingFetcher> {
        val filterIds = listOf("cat")
        val rows = (0 until count).map { i ->
            TvGuideChannelRow(item = item("Canal $i", listOrder = i, streamId = "s$i"), listOrder = i, rowId = i.toLong())
        }
        val plan = listOf(TvGuidePlaylistPlan(playlistId = 1L, playlistName = "Playlist 1", categories = listOf(TvGuideCategoryPlan(filterIds))))
        val fetcher = CountingFetcher(mapOf((1L to filterIds) to rows))
        return plan to fetcher
    }

    @Test
    fun `pagina profunda no reescanea desde el principio`() = runBlocking {
        val totalChannels = 2000
        val pageSize = 20
        val (plan, fetcher) = buildSingleCategoryCatalog(totalChannels)

        var cursor = TvGuideChannelCursor.START
        var pagesLoaded = 0
        // Avanza hasta la página 50 (posiciones 980..999) sin mirar el resultado todavía.
        while (pagesLoaded < 50) {
            val (_, next) = pageAllChannels(plan, cursor, pageSize, useCompositeKeys = false, fetch = fetcher)
            assertTrue("El catálogo no debería agotarse antes de la página 50", next != null)
            cursor = next!!
            pagesLoaded++
        }

        // Una sola categoría en todo el plan: si se reescaneara desde el principio en cada
        // página, el número de llamadas a fetch() crecería con la profundidad (O(n) llamadas
        // para pedir la página N). Con recorrido reanudable, cada página cuesta como mucho 1
        // llamada a fetch() (la categoría no se agota hasta la última página), así que tras 50
        // páginas el contador de llamadas debe ser ~50, no cientos ni miles.
        val key = 1L to listOf("cat")
        val calls = fetcher.callCount[key] ?: 0
        assertTrue(
            "El coste de paginar no debe crecer con la profundidad: se esperaban ~50 llamadas a fetch(), hubo $calls",
            calls in 1..60
        )

        // Pide explícitamente la página profunda (51) y confirma que sigue costando 1 llamada
        // más -- no una llamada por cada canal ya visto.
        val callsBefore = fetcher.callCount[key] ?: 0
        val (deepPage, _) = pageAllChannels(plan, cursor, pageSize, useCompositeKeys = false, fetch = fetcher)
        val callsAfter = fetcher.callCount[key] ?: 0
        assertEquals("Pedir una página profunda debe costar exactamente 1 llamada a fetch()", 1, callsAfter - callsBefore)
        assertEquals(pageSize, deepPage.size)
        // Página 51 (0-indexed 50) cubre listOrder 1000..1019.
        assertEquals("Canal 1000", deepPage.first().item.name)
        assertEquals("Canal 1019", deepPage.last().item.name)
    }

    @Test
    fun `orden final de 27000 canales multi-playlist multi-categoria es identico paginado o de una vez`() = runBlocking {
        // Escala real mencionada por el usuario: 27000 canales, repartidos en varias playlists,
        // cada una con varias categorías seleccionadas, con solapamiento (canales duplicados
        // entre categorías/playlists) para ejercitar también la deduplicación.
        val playlist1Cat1 = (0 until 10000).map { i ->
            TvGuideChannelRow(item("P1C1-$i", i, streamId = "p1c1-$i"), listOrder = i, rowId = i.toLong())
        }
        val playlist1Cat2 = (0 until 5000).map { i ->
            // Los primeros 500 se solapan con playlist1Cat1 (mismo streamId) para probar dedup.
            val streamId = if (i < 500) "p1c1-$i" else "p1c2-$i"
            TvGuideChannelRow(item("P1C2-$i", i, streamId = streamId), listOrder = i, rowId = i.toLong())
        }
        val playlist2Cat1 = (0 until 12000).map { i ->
            TvGuideChannelRow(item("P2C1-$i", i, streamId = "p2c1-$i"), listOrder = i, rowId = i.toLong())
        }

        val filter1 = listOf("catA")
        val filter2 = listOf("catB")
        val plan = listOf(
            TvGuidePlaylistPlan(playlistId = 1L, playlistName = "Playlist 1", categories = listOf(TvGuideCategoryPlan(filter1), TvGuideCategoryPlan(filter2))),
            TvGuidePlaylistPlan(playlistId = 2L, playlistName = "Playlist 2", categories = listOf(TvGuideCategoryPlan(filter1)))
        )
        val fetcher = CountingFetcher(
            mapOf(
                (1L to filter1) to playlist1Cat1,
                (1L to filter2) to playlist1Cat2,
                (2L to filter1) to playlist2Cat1
            )
        )

        // Recorrido de una sola vez (limit grande, una sola llamada por categoría).
        val (fullResult, fullNextCursor) = pageAllChannels(plan, TvGuideChannelCursor.START, limit = 100_000, useCompositeKeys = false, fetch = fetcher)
        assertNull("Con limit suficiente para todo el catálogo, el cursor final debe ser null (agotado)", fullNextCursor)

        // Recorrido paginado en páginas de 20 (tamaño real de CHANNEL_BATCH_SIZE) usando un
        // fetcher independiente (mismos datos, contador aparte) para no mezclar el conteo de
        // llamadas con el recorrido de una sola vez.
        val pagedFetcher = CountingFetcher(
            mapOf(
                (1L to filter1) to playlist1Cat1,
                (1L to filter2) to playlist1Cat2,
                (2L to filter1) to playlist2Cat1
            )
        )
        val pagedResult = ArrayList<com.trama.trama.data.model.tv.TvGuideChannelEntry>()
        var cursor: TvGuideChannelCursor? = TvGuideChannelCursor.START
        var safetyCounter = 0
        while (cursor != null) {
            val (page, next) = pageAllChannels(plan, cursor, limit = 20, useCompositeKeys = false, fetch = pagedFetcher)
            pagedResult += page
            cursor = next
            safetyCounter++
            assertTrue("Demasiadas páginas: posible bucle infinito", safetyCounter < 5000)
        }

        // El orden observable (y el contenido tras deduplicar) debe ser EXACTAMENTE igual,
        // canal a canal, se pagine o no.
        assertEquals(fullResult.size, pagedResult.size)
        assertEquals(fullResult.map { it.item.name }, pagedResult.map { it.item.name })
        assertEquals(fullResult.map { it.playlistId }, pagedResult.map { it.playlistId })

        // Verifica también la deduplicación: los 500 streamId solapados de playlist1Cat2 no
        // deben aparecer duplicados, y el total esperado es 10000 + (5000 - 500) + 12000.
        assertEquals(10000 + 4500 + 12000, fullResult.size)
    }

    @Test
    fun `cursor con limit menor que el lote no reescanea la categoria ya confirmada agotada`() = runBlocking {
        val (plan, fetcher) = buildSingleCategoryCatalog(count = 5)
        var cursor = TvGuideChannelCursor.START

        val (page1, next1) = pageAllChannels(plan, cursor, limit = 5, useCompositeKeys = false, fetch = fetcher)
        assertEquals(5, page1.size)
        cursor = next1!!

        // El catálogo tiene exactamente 5 canales y ya se devolvieron los 5: la siguiente
        // página debe confirmar que está vacía con una única llamada a fetch(), y a partir de
        // ahí el cursor final debe quedar agotado (null).
        val callsBefore = fetcher.callCount.values.sum()
        val (page2, next2) = pageAllChannels(plan, cursor, limit = 5, useCompositeKeys = false, fetch = fetcher)
        val callsAfter = fetcher.callCount.values.sum()
        assertTrue(page2.isEmpty())
        assertNull(next2)
        assertEquals("Confirmar el agotamiento debe costar como mucho 1 llamada más", 1, callsAfter - callsBefore)
    }
}
