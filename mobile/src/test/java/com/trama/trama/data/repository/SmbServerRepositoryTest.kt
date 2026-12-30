package com.trama.trama.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.trama.trama.data.local.database.UserSettingsDatabase
import com.trama.trama.data.local.entities.SmbServerEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class SmbServerRepositoryTest {

    private lateinit var db: UserSettingsDatabase
    private lateinit var repository: SmbServerRepository

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, UserSettingsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SmbServerRepository(db.smbServerDao())
    }

    @After
    fun tearDown() = db.close()

    private fun server(name: String = "NAS", host: String = "192.168.1.30", share: String = "SAMBA") =
        SmbServerEntity(name = name, host = host, share = share, username = "usuario", password = "clave")

    @Test
    fun `guardar un servidor nuevo lo deja en la lista con su id`() = runBlocking {
        val id = repository.save(server()).getOrThrow()
        assertTrue(id > 0)
        assertEquals(listOf("NAS"), repository.all().map { it.name })
        assertEquals(id, repository.get(id)?.id)
    }

    @Test
    fun `guardar con el mismo id actualiza en vez de duplicar`() = runBlocking {
        val id = repository.save(server()).getOrThrow()
        repository.save(server(name = "NAS salon").copy(id = id)).getOrThrow()
        val all = repository.all()
        assertEquals(1, all.size)
        assertEquals("NAS salon", all.first().name)
    }

    @Test
    fun `los datos se recortan antes de guardarse`() = runBlocking {
        val id = repository.save(server(name = "  NAS  ", host = " 192.168.1.30 ", share = " SAMBA ")).getOrThrow()
        val saved = repository.get(id)!!
        assertEquals("NAS", saved.name)
        assertEquals("192.168.1.30", saved.host)
        assertEquals("SAMBA", saved.share)
    }

    @Test
    fun `sin nombre o direccion no se guarda`() = runBlocking {
        assertTrue(repository.save(server(name = " ")).isFailure)
        assertTrue(repository.save(server(host = "")).isFailure)
        assertTrue(repository.all().isEmpty())
    }

    @Test
    fun `el recurso compartido es opcional y queda vacio`() = runBlocking {
        val id = repository.save(server(share = "  ")).getOrThrow()
        assertEquals("", repository.get(id)?.share)
    }

    @Test
    fun `borrar quita el servidor`() = runBlocking {
        val id = repository.save(server()).getOrThrow()
        repository.delete(id)
        assertNull(repository.get(id))
    }

    @Test
    fun `la lista sale ordenada por nombre sin distinguir mayusculas`() = runBlocking {
        repository.save(server(name = "zeta")).getOrThrow()
        repository.save(server(name = "Alfa")).getOrThrow()
        repository.save(server(name = "beta")).getOrThrow()
        assertEquals(listOf("Alfa", "beta", "zeta"), repository.all().map { it.name })
    }

    @Test
    fun `el servidor se convierte en la configuracion de SMB que usa la grabacion`() {
        val config = server().toRecordingConfig()
        assertEquals("192.168.1.30", config.host)
        assertEquals("SAMBA", config.share)
        assertEquals("usuario", config.username)
        assertEquals("clave", config.password)
    }
}
