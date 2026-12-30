package com.trama.trama.ui.androidtv.epg

import com.trama.trama.data.local.model.GuideDoubleClickAction
import com.trama.trama.ui.androidtv.epg.GuideDoubleClickPolicy.Outcome
import com.trama.trama.ui.androidtv.epg.GuideDoubleClickPolicy.Timing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideDoubleClickPolicyTest {

    @Test fun `por defecto es el menu de grabacion`() {
        assertEquals(GuideDoubleClickAction.RECORDING, GuideDoubleClickAction.DEFAULT)
        assertEquals(GuideDoubleClickAction.RECORDING, GuideDoubleClickAction.fromStorage(null))
        assertEquals(GuideDoubleClickAction.RECORDING, GuideDoubleClickAction.fromStorage("basura"))
    }

    @Test fun `el valor guardado se recupera`() {
        GuideDoubleClickAction.entries.forEach {
            assertEquals(it, GuideDoubleClickAction.fromStorage(it.storageValue))
        }
    }

    @Test fun `ninguno no espera segundo OK ni abre nada`() {
        assertFalse(GuideDoubleClickPolicy.waitsForSecondClick(GuideDoubleClickAction.NONE))
        Timing.entries.forEach {
            assertEquals(Outcome.NOTHING, GuideDoubleClickPolicy.decide(GuideDoubleClickAction.NONE, it))
        }
    }

    @Test fun `grabacion y opciones de canal esperan segundo OK`() {
        assertTrue(GuideDoubleClickPolicy.waitsForSecondClick(GuideDoubleClickAction.RECORDING))
        assertTrue(GuideDoubleClickPolicy.waitsForSecondClick(GuideDoubleClickAction.CHANNEL_OPTIONS))
    }

    @Test fun `grabacion abre menu en directo y futuro`() {
        assertEquals(Outcome.SHOW_RECORDING_MENU, GuideDoubleClickPolicy.decide(GuideDoubleClickAction.RECORDING, Timing.LIVE))
        assertEquals(Outcome.SHOW_RECORDING_MENU, GuideDoubleClickPolicy.decide(GuideDoubleClickAction.RECORDING, Timing.FUTURE))
    }

    @Test fun `grabacion no abre nada en pasado ni hueco`() {
        assertEquals(Outcome.NOTHING, GuideDoubleClickPolicy.decide(GuideDoubleClickAction.RECORDING, Timing.PAST))
        assertEquals(Outcome.NOTHING, GuideDoubleClickPolicy.decide(GuideDoubleClickAction.RECORDING, Timing.GAP))
    }

    @Test fun `opciones de canal se abren siempre`() {
        Timing.entries.forEach {
            assertEquals(Outcome.SHOW_CHANNEL_OPTIONS, GuideDoubleClickPolicy.decide(GuideDoubleClickAction.CHANNEL_OPTIONS, it))
        }
    }
}
