package com.trama.trama.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackErrorLogTest {

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun guardaElCodigoYElServidorSinCredenciales() {
        val file = folder.newFile("e.log")
        PlaybackErrorLog(file).add("LIVE", 403, "http://panel.test:8080/live/zoe77/s3cr3t/123.ts", "Canal Uno", "IOException", "login+retry")
        val line = file.readText()
        listOf("LIVE", "http=403", "panel.test", "Canal Uno", "IOException", "login+retry").forEach { assertTrue(it, it in line) }
        assertFalse("zoe77" in line || "s3cr3t" in line)
    }

    @Test
    fun soloConservaLasUltimasLineas() {
        val file = folder.newFile("e.log")
        val log = PlaybackErrorLog(file, maxLines = 3)
        repeat(5) { log.add("VOD", null, "http://p.test/x", "t$it", null, "giveup") }
        val lines = file.readLines()
        assertEquals(3, lines.size)
        assertTrue("t4" in lines.last())
    }
}
