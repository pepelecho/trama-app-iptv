package com.trama.trama.player.core

import com.trama.trama.player.core.FailureRetryPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class FailureRetryPolicyTest {

    private fun decide(status: Int?, refusals: Int = 0, live: Boolean = true, vodRetried: Boolean = false, auto: Boolean = true) =
        FailureRetryPolicy.decide(status, refusals, live, vodRetried, auto)

    @Test
    fun unRechazoSeReintentaDosVecesConEsperaYTrasIniciarSesion() {
        assertEquals(Action.LoginAndRetry(3_000), decide(403))
        assertEquals(Action.LoginAndRetry(8_000), decide(403, refusals = 1, live = false))
        assertEquals(Action.GiveUp, decide(403, refusals = 2))
    }

    @Test
    fun peliculasYSeriesTienenUnSegundoIntento() {
        assertEquals(Action.RetryOnce(2_000), decide(null, live = false))
        assertEquals(Action.RetryOnce(2_000), decide(500, live = false))
        assertEquals(Action.GiveUp, decide(500, live = false, vodRetried = true))
    }

    @Test
    fun elDirectoSigueComoAntes() {
        assertEquals(Action.Default, decide(500))
        assertEquals(Action.Default, decide(null))
    }

    @Test
    fun sinReintentoAutomaticoElDirectoNoSeReintenta() {
        assertEquals(Action.Default, decide(403, auto = false))
    }
}
