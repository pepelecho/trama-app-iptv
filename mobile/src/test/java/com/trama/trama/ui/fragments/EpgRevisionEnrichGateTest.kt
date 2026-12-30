package com.trama.trama.ui.fragments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Trama (H4): reproduce la carrera real entre `TvEpgService.indexRevisions` y
 * `TvViewModel.loadedEntries` que existía antes de la corrección -- una revisión "EPG READY" que
 * llegaba con `loadedEntries` vacío (ventana entre `resetCategoryState()` y que
 * `appendNextBatch()` la rellenara de nuevo) se descartaba en silencio y no se volvía a aplicar
 * nunca. Prueba directamente [EpgRevisionEnrichGate], la clase pura a la que se extrajo ese
 * estado -- `TvViewModel` no se puede instanciar en un test JVM puro (siete dependencias
 * concretas con Room/Context detrás, sin Robolectric en este módulo).
 */
class EpgRevisionEnrichGateTest {

    @Test
    fun `revision que llega con loadedEntries vacio no se pierde, se aplica al rellenarse`() {
        val gate = EpgRevisionEnrichGate()

        // Simula: `resetCategoryState()` acaba de vaciar `loadedEntries`, y justo en ese hueco
        // llega una revisión "EPG READY" de un refresco en segundo plano.
        val immediate = gate.onRevisionEmitted(revision = 5L, hasLoadedEntries = false)
        assertNull("Con loadedEntries vacio no hay nada que enriquecer todavia -- se queda pendiente, no se aplica ya", immediate)

        // Antes de la corrección, este momento (loadedEntries sigue vacío mientras dura la
        // ventana) era exactamente donde la revisión se perdía para siempre.
        // Ahora, en cuanto `appendNextBatch()` rellena `loadedEntries` (startCategory()),
        // se consulta la pendiente y SÍ debe recuperarse.
        val applied = gate.consumePendingRevision()
        assertEquals("La revision que llego durante la ventana vacia debe aplicarse en cuanto hay canales", 5L, applied)

        // Una segunda consulta no debe repetir la misma revisión ya consumida.
        assertNull(gate.consumePendingRevision())
    }

    @Test
    fun `revision que llega con canales ya cargados se aplica de inmediato`() {
        val gate = EpgRevisionEnrichGate()
        val applied = gate.onRevisionEmitted(revision = 1L, hasLoadedEntries = true)
        assertEquals(1L, applied)
    }

    @Test
    fun `una revision igual o mas antigua que la ya aplicada se ignora`() {
        val gate = EpgRevisionEnrichGate()
        assertEquals(1L, gate.onRevisionEmitted(revision = 1L, hasLoadedEntries = true))

        // Misma revisión otra vez (p. ej. el StateFlow se re-suscribe): no debe reprocesarse.
        assertNull(gate.onRevisionEmitted(revision = 1L, hasLoadedEntries = true))

        // Una revisión más antigua tampoco (no debería poder ocurrir en la práctica, pero la
        // guarda debe sostenerse igual).
        assertNull(gate.onRevisionEmitted(revision = 0L, hasLoadedEntries = true))
    }

    @Test
    fun `una revision mas nueva tras aplicar la pendiente se sigue aplicando`() {
        val gate = EpgRevisionEnrichGate()

        // Revisión 1 llega vacío, se consume al rellenar.
        gate.onRevisionEmitted(revision = 1L, hasLoadedEntries = false)
        assertEquals(1L, gate.consumePendingRevision())

        // Más tarde, con canales ya cargados, llega una revisión 2 real (nuevo refresco EPG) --
        // debe aplicarse de inmediato, no quedar bloqueada por la anterior.
        assertEquals(2L, gate.onRevisionEmitted(revision = 2L, hasLoadedEntries = true))
    }

    @Test
    fun `solo la ultima revision pendiente sobrevive si llegan varias antes de rellenar`() {
        val gate = EpgRevisionEnrichGate()

        // Ráfaga de revisiones mientras loadedEntries sigue vacío -- solo debe importar la más
        // reciente cuando por fin se consulte (coalescing, no una cola).
        gate.onRevisionEmitted(revision = 3L, hasLoadedEntries = false)
        gate.onRevisionEmitted(revision = 4L, hasLoadedEntries = false)
        gate.onRevisionEmitted(revision = 7L, hasLoadedEntries = false)

        assertEquals(7L, gate.consumePendingRevision())
        assertNull(gate.consumePendingRevision())
    }

    @Test
    fun `consumir pendiente sin que hubiera ninguna no aplica nada`() {
        val gate = EpgRevisionEnrichGate()
        assertNull(gate.consumePendingRevision())
    }
}
