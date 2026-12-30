package com.trama.trama.backup.modules.smbservers

import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.entities.SmbServerEntity
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los servidores SMB viajan en la copia de seguridad: ida y vuelta fiel y validación básica. */
class SmbServersBackupTest {

    private val handler = SmbServersBackupHandler(smbServerDao = null)

    private val sample = listOf(
        SmbServerDto(name = "NAS salon", host = "192.168.1.30", share = "SAMBA", username = "usuario", password = "clave"),
        SmbServerDto(name = "Invitado", host = "10.0.0.5", share = "Users", username = null, password = null)
    )

    @Test
    fun `la serializacion y la lectura devuelven los mismos servidores`() {
        val json = handler.toJson(sample) as JSONArray
        val result = handler.fromJson(json)
        assertTrue(result is ValidationResult.Valid)
        assertEquals(sample, (result as ValidationResult.Valid).value)
    }

    @Test
    fun `un servidor sin nombre o sin direccion no es valido`() {
        val sinNombre = sample[0].copy(name = " ")
        val sinHost = sample[1].copy(host = "")
        assertTrue(handler.validate(listOf(sinNombre)) is ValidationResult.Invalid)
        assertTrue(handler.validate(listOf(sinHost)) is ValidationResult.Invalid)
        assertTrue(handler.validate(sample) is ValidationResult.Valid)
    }

    @Test
    fun `una entrada que no es un objeto JSON se rechaza`() {
        val result = handler.fromJson(JSONArray().put("texto"))
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun `la entidad y el dto se convierten sin perder datos`() {
        val entity = SmbServerEntity(id = 7, name = "NAS", host = "h", share = "s", username = "u", password = "p")
        val dto = entity.toDto()
        assertEquals(SmbServerDto("NAS", "h", "s", "u", "p"), dto)
        assertEquals(entity.copy(id = 0), dto.toEntity())
    }
}
