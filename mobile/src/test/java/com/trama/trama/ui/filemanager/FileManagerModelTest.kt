package com.trama.trama.ui.filemanager

import com.trama.trama.data.local.entities.SmbServerEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileManagerModelTest {

    private val nas = SmbServerEntity(id = 1, name = "NAS salon", host = "192.168.1.30", share = "SAMBA")
    private val casa = SmbServerEntity(id = 2, name = "Servidor casa", host = "10.0.0.5", share = "Users")

    @Test
    fun `las ubicaciones listan primero lo local, luego los servidores y al final anadir`() {
        val items = FileManagerModel.locations(
            localVolumes = listOf(LocalVolume("Almacenamiento interno", "/storage/emulated/0", "24 GB libres")),
            servers = listOf(nas, casa),
            includeLocal = true
        )
        assertEquals(4, items.size)
        assertTrue(items[0] is LocationItem.Local)
        assertEquals("NAS salon", (items[1] as LocationItem.Server).server.name)
        assertEquals("Servidor casa", (items[2] as LocationItem.Server).server.name)
        assertTrue(items[3] is LocationItem.AddServer)
    }

    @Test
    fun `sin almacenamiento local (movil) solo salen servidores y anadir`() {
        val items = FileManagerModel.locations(emptyList(), listOf(nas), includeLocal = false)
        assertEquals(2, items.size)
        assertTrue(items[0] is LocationItem.Server)
        assertTrue(items[1] is LocationItem.AddServer)
    }

    @Test
    fun `sin servidores y sin local queda solo anadir servidor`() {
        val items = FileManagerModel.locations(emptyList(), emptyList(), includeLocal = false)
        assertEquals(listOf(LocationItem.AddServer), items)
    }

    @Test
    fun `la ruta de un servidor empieza por su nombre y recurso`() {
        val crumbs = FileManagerModel.smbBreadcrumb(nas, "backups\\2026")
        assertEquals(listOf("NAS salon", "SAMBA", "backups", "2026"), crumbs)
    }

    @Test
    fun `un servidor sin recurso fijo muestra los recursos como carpetas de la ruta`() {
        val sinRecurso = nas.copy(share = "")
        assertEquals(listOf("NAS salon"), FileManagerModel.smbBreadcrumb(sinRecurso, ""))
        assertEquals(listOf("NAS salon", "SAMBA", "backups"), FileManagerModel.smbBreadcrumb(sinRecurso, "SAMBA/backups"))
    }

    @Test
    fun `con el recurso sin fijar la primera carpeta de la ruta es el recurso`() {
        val sinRecurso = nas.copy(share = "")
        val (server, path) = FileManagerModel.resolveShare(sinRecurso, "SAMBA/backups/2026")
        assertEquals("SAMBA", server.share)
        assertEquals("backups/2026", path)
        val (fixed, same) = FileManagerModel.resolveShare(nas, "backups")
        assertEquals("SAMBA", fixed.share)
        assertEquals("backups", same)
    }

    @Test
    fun `la raiz de un servidor muestra solo nombre y recurso`() {
        assertEquals(listOf("NAS salon", "SAMBA"), FileManagerModel.smbBreadcrumb(nas, ""))
    }

    @Test
    fun `la ruta local se parte por carpetas bajo el volumen`() {
        val crumbs = FileManagerModel.localBreadcrumb(
            volumeName = "Almacenamiento interno",
            volumePath = "/storage/emulated/0",
            path = "/storage/emulated/0/Movies/Grabaciones"
        )
        assertEquals(listOf("Almacenamiento interno", "Movies", "Grabaciones"), crumbs)
    }

    @Test
    fun `la raiz de un volumen local muestra solo su nombre`() {
        val crumbs = FileManagerModel.localBreadcrumb("USB", "/storage/1234-5678", "/storage/1234-5678")
        assertEquals(listOf("USB"), crumbs)
    }

    @Test
    fun `el tamano se muestra en unidades legibles`() {
        assertEquals("2,1 MB", FileManagerModel.formatSize(2_202_009L))
        assertEquals("512 KB", FileManagerModel.formatSize(524_288L))
        assertEquals("1,5 GB", FileManagerModel.formatSize(1_610_612_736L))
        assertEquals("0 B", FileManagerModel.formatSize(0))
    }
}
