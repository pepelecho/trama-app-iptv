package com.trama.trama.core.net.splitvpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SplitVpnDestinationsTest {

    // ------------------------------------------------------------ DestinationFilter

    @Test fun hostOfUrl_stripsCredentialsPathAndQuery() {
        assertEquals(
            "provider.example.com",
            DestinationFilter.hostOfUrl("http://user:secret@PROVIDER.example.com:8080/live/user/pass/1234.ts?token=abc")
        )
    }

    @Test fun hostOfUrl_rejectsNonHttpAndIpv6() {
        assertNull(DestinationFilter.hostOfUrl("file:///sdcard/a.ts"))
        assertNull(DestinationFilter.hostOfUrl("http://[2001:db8::1]/a"))
        assertNull(DestinationFilter.hostOfUrl("not a url"))
    }

    @Test fun sanitizeHost_rejectsLocalAndMalformed() {
        assertNull(DestinationFilter.sanitizeHost("localhost"))
        assertNull(DestinationFilter.sanitizeHost("router.lan"))
        assertNull(DestinationFilter.sanitizeHost("intranet"))
        assertNull(DestinationFilter.sanitizeHost("bad_host.example.com"))
        assertNull(DestinationFilter.sanitizeHost("-bad.example.com"))
        assertNull(DestinationFilter.sanitizeHost("a.b.123"))
        assertNull(DestinationFilter.sanitizeHost("exa mple.com"))
        assertEquals("balancer.example.net", DestinationFilter.sanitizeHost("Balancer.Example.net."))
    }

    @Test fun publicIpv4() {
        assertEquals("93.184.216.34", DestinationFilter.sanitizeHost("93.184.216.34"))
        assertEquals("93.184.216.34", DestinationFilter.sanitizeIp("93.184.216.34"))
        listOf(
            "10.0.0.1", "192.168.1.1", "172.16.0.1", "172.31.255.255", "127.0.0.1", "169.254.1.1",
            "100.64.0.1", "0.0.0.0", "224.0.0.1", "255.255.255.255", "198.51.100.7"
        ).forEach { assertNull("debe rechazar $it", DestinationFilter.sanitizeIp(it)) }
        assertEquals("172.32.0.1", DestinationFilter.sanitizeIp("172.32.0.1"))
    }

    @Test fun ipv4Parsing_isStrict() {
        listOf("1.2.3", "1.2.3.4.5", "256.1.1.1", "01.2.3.4", "1.2.3.-4", "1.2.3.4 ").forEach {
            assertFalse("no es IPv4: '$it'", DestinationFilter.isIpv4Literal(it))
        }
    }

    // ------------------------------------------------------------ DestinationEvent

    @Test fun event_isSingleLineJsonWithoutSecrets() {
        val e = DestinationEvent(
            kind = "http_hop", sourceComponent = "stream-directo", resourceType = "live_stream",
            requestedHost = "provider.example.com", destinationIp = "1.2.3.4", ipSource = "connection",
            httpStatus = 302, redirectToHost = "balancer.example.net",
            redirectChain = listOf("provider.example.com"), hop = 0
        )
        val line = e.toJsonLine("abc", 1_760_000_000_000L, "streamer", "0.1.1")
        assertFalse(line.contains('\n'))
        val o = JSONObject(line)
        assertEquals(1, o.getInt("schema_version"))
        assertEquals("provider.example.com", o.getString("requested_host"))
        assertEquals("balancer.example.net", o.getString("redirect_to_host"))
        assertEquals("connection", o.getString("ip_source"))
        assertFalse(o.has("final_host"))
        assertTrue(o.getString("timestamp").endsWith("Z"))
    }

    @Test fun event_dedupKeyIgnoresTimeButNotDestination() {
        val a = DestinationEvent("http_hop", "xtream", "panel_api", "a.example.com", "1.1.1.1")
        val b = a.copy(destinationIp = "1.1.1.2")
        assertEquals(a.dedupKey(), a.copy().dedupKey())
        assertFalse(a.dedupKey() == b.dedupKey())
    }

    // ------------------------------------------------------------ DestinationSpool

    private fun tmp(): File = Files.createTempDirectory("splitvpn").toFile()

    @Test fun spool_batchLifecycleAndCrashRecovery() {
        val dir = tmp()
        val s = DestinationSpool(dir)
        s.append("""{"a":1}""")
        s.append("""{"a":2}""")
        // línea truncada por un corte de energía: no debe llegar al lote
        File(dir, "pending.jsonl").appendText("""{"a":3""")
        val batch = s.beginBatch()!!
        assertEquals(listOf("""{"a":1}""", """{"a":2}"""), batch)
        // "reinicio" antes de confirmar: el mismo lote vuelve a salir
        val s2 = DestinationSpool(dir)
        assertEquals(batch, s2.beginBatch())
        s2.commitBatch()
        assertNull(s2.beginBatch())
        assertFalse(s2.hasWork())
    }

    @Test fun spool_dropsOldestWhenTooBig() {
        val s = DestinationSpool(tmp(), maxPendingBytes = 200)
        var dropped = 0
        repeat(20) { dropped += s.append("""{"padding":"xxxxxxxxxxxxxxxxxxxx"}""") }
        assertTrue(dropped > 0)
        assertTrue(s.pendingBytes() <= 200 + 40)
    }

    // ------------------------------------------------------------ retención de inbox

    private val day = 24L * 60 * 60 * 1000

    @Test fun staleInbox_pendingBatchesSurviveSevenDays_orphanTmpDoNot() {
        val serverNow = 1_000 * day
        val entries = listOf(
            "." to serverNow,                          // referencia: última escritura en la carpeta
            "pending8d.jsonl" to serverNow - 8 * day,  // pendiente: Windows puede seguir necesitándolo
            "pending29d.jsonl" to serverNow - 29 * day,
            "abandoned.jsonl" to serverNow - 31 * day, // sin sincronizador desde hace un mes
            "orphan.tmp" to serverNow - 9 * day,
            "freshtmp.tmp" to serverNow - 2 * day,
            "notes.txt" to serverNow - 90 * day        // no es nuestro: nunca se toca
        )
        assertEquals(listOf("abandoned.jsonl", "orphan.tmp"), staleInboxNames(entries, 7 * day, 30 * day))
    }

    @Test fun staleInbox_wrongDeviceClockCannotDeleteFreshBatches() {
        // La referencia sale del servidor, no del reloj del dispositivo: lotes de hoy nunca son viejos.
        val serverNow = 5 * day
        val entries = listOf("a.jsonl" to serverNow - 1000, "b.tmp" to serverNow)
        assertTrue(staleInboxNames(entries, 7 * day, 30 * day).isEmpty())
        assertTrue(staleInboxNames(emptyList(), 7 * day, 30 * day).isEmpty())
    }

    // ------------------------------------------------------------ DestinationRecorder (pipeline)

    private fun awaitPending(spool: DestinationSpool) {
        val deadline = System.currentTimeMillis() + 3_000
        while (spool.pendingBytes() == 0L && System.currentTimeMillis() < deadline) Thread.sleep(20)
    }

    @Test fun recorder_redirectChainToIpLiteral_andRetryWithoutLoss() {
        val spool = DestinationSpool(tmp())
        var online = false
        val delivered = mutableListOf<Pair<String, String>>()
        DestinationRecorder.installForTest(spool, DestinationSink { name, bytes ->
            if (!online) Result.failure(java.io.IOException("SMB caído"))
            else { delivered += name to String(bytes); Result.success(Unit) }
        })

        // provider.example.com -> balancer.example.net -> 93.184.216.34 (cadena real observada por el usuario)
        DestinationRecorder.onHttpHop("xtream", "provider.example.com", "9.9.9.1", 302, "balancer.example.net", emptyList())
        DestinationRecorder.onHttpHop("xtream", "balancer.example.net", "9.9.9.2", 302, "93.184.216.34", listOf("provider.example.com"))
        DestinationRecorder.onHttpHop("xtream", "93.184.216.34", "93.184.216.34", 200, null, listOf("provider.example.com", "balancer.example.net"))
        // duplicado exacto: no debe volver a registrarse
        DestinationRecorder.onHttpHop("xtream", "provider.example.com", "9.9.9.1", 302, "balancer.example.net", emptyList())
        // IP privada: nunca se registra
        DestinationRecorder.onHttpHop("xtream", "192.168.1.30", "192.168.1.30", 200, null, emptyList())
        // el calentamiento de TLS hacia Google no es un destino de Trama
        DestinationRecorder.onRequest("warmup-tls", "https://clients3.google.com/generate_204")

        val deadline = System.currentTimeMillis() + 3_000
        while (spool.pendingBytes() < 600 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        Thread.sleep(100)

        DestinationRecorder.flushNowForTest() // SMB caído: no se pierde nada
        assertTrue(delivered.isEmpty())
        assertTrue(spool.hasWork())

        online = true
        DestinationRecorder.flushNowForTest()
        assertEquals(1, delivered.size)
        val lines = delivered[0].second.trim().lines().map { JSONObject(it) }
        assertEquals(3, lines.size)
        assertEquals("provider.example.com", lines[0].getString("requested_host"))
        assertEquals("balancer.example.net", lines[0].getString("redirect_to_host"))
        assertEquals("93.184.216.34", lines[2].getString("destination_ip"))
        assertEquals("93.184.216.34", lines[2].getString("final_host"))
        assertEquals(3, lines[2].getJSONArray("redirect_chain").length())
        assertFalse(spool.hasWork())
    }
}
