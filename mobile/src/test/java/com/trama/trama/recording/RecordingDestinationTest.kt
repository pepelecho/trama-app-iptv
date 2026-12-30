package com.trama.trama.recording

import com.trama.trama.data.local.entities.SmbServerEntity
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Elegir una carpeta en el gestor de archivos fija el destino de las grabaciones de una sola vez. */
class RecordingDestinationTest {

    private val nas = SmbServerEntity(
        id = 3, name = "NAS salon", host = "192.168.1.30", share = "SAMBA", username = "usuario", password = "clave"
    )

    @Test
    fun `una carpeta de un servidor SMB copia sus datos y deja la conexion lista`() {
        val result = RecordingDestination.smb(AppConfig(), nas, "Grabaciones/Trama")
        assertEquals(RecordingStorageType.SMB, result.recordingStorageType)
        assertEquals("192.168.1.30", result.recordingSmbHost)
        assertEquals("SAMBA", result.recordingSmbShare)
        assertEquals("usuario", result.recordingSmbUsername)
        assertEquals("clave", result.recordingSmbPassword)
        assertEquals("Grabaciones/Trama", result.recordingSmbPath)
        assertTrue(result.recordingSmbConnected)
    }

    @Test
    fun `la raiz del recurso se guarda como sin carpeta`() {
        assertNull(RecordingDestination.smb(AppConfig(), nas, "").recordingSmbPath)
    }

    @Test
    fun `un servidor sin credenciales borra las anteriores`() {
        val previous = AppConfig(recordingSmbUsername = "otro", recordingSmbPassword = "otra")
        val open = nas.copy(username = null, password = null)
        val result = RecordingDestination.smb(previous, open, "")
        assertNull(result.recordingSmbUsername)
        assertNull(result.recordingSmbPassword)
    }

    @Test
    fun `una carpeta local pasa a almacenamiento interno por ruta y no toca el SMB`() {
        val previous = AppConfig(recordingStorageType = RecordingStorageType.SMB, recordingSmbHost = "h", recordingStorageTreeUri = "content://x")
        val result = RecordingDestination.local(previous, "/storage/emulated/0/Movies")
        assertEquals(RecordingStorageType.INTERNAL, result.recordingStorageType)
        assertEquals("/storage/emulated/0/Movies", result.recordingInternalFolder)
        assertNull(result.recordingStorageTreeUri)
        assertEquals("h", result.recordingSmbHost)
    }
}
