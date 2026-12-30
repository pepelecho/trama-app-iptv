package com.trama.trama.backup.modules.splitvpn

import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.core.net.splitvpn.SplitVpnSettings
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Las opciones del registro de destinos (split VPN, beta) viajan en la copia de seguridad. */
class SplitVpnBackupTest {

    private class FakeSettings(
        override var enabled: Boolean = false,
        override var folder: String = "trama-split-vpn"
    ) : SplitVpnSettings

    @Test
    fun `exporta y restaura el interruptor y la carpeta`() = runBlocking {
        val source = FakeSettings(enabled = true, folder = "mi-carpeta")
        val json = SplitVpnBackupHandler(source).let { it.toJson(it.export()) } as JSONObject

        val target = FakeSettings()
        val handler = SplitVpnBackupHandler(target)
        val parsed = handler.fromJson(json)
        assertTrue(parsed is ValidationResult.Valid)
        val validated = handler.validate((parsed as ValidationResult.Valid).value)
        assertTrue(validated is ValidationResult.Valid)
        handler.restore((validated as ValidationResult.Valid).value)

        assertEquals(true, target.enabled)
        assertEquals("mi-carpeta", target.folder)
    }

    @Test
    fun `un campo ausente deja el valor actual`() = runBlocking {
        val target = FakeSettings(enabled = true, folder = "actual")
        val handler = SplitVpnBackupHandler(target)
        val parsed = handler.fromJson(JSONObject()) as ValidationResult.Valid
        handler.restore((handler.validate(parsed.value) as ValidationResult.Valid).value)

        assertEquals(true, target.enabled)
        assertEquals("actual", target.folder)
    }

    @Test
    fun `una carpeta con caracteres peligrosos se rechaza`() {
        val handler = SplitVpnBackupHandler(FakeSettings())
        val parsed = handler.fromJson(JSONObject().put("folder", "../etc")) as ValidationResult.Valid
        assertTrue(handler.validate(parsed.value) is ValidationResult.Invalid)
    }

    @Test
    fun `un interruptor que no es booleano es invalido`() {
        val handler = SplitVpnBackupHandler(FakeSettings())
        assertTrue(handler.fromJson(JSONObject().put("enabled", "si")) is ValidationResult.Invalid)
    }
}
