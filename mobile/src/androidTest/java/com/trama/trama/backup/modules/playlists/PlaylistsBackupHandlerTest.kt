package com.trama.trama.backup.modules.playlists

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.PlaylistType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaylistsBackupHandlerTest {

    private lateinit var database: TramaDatabase
    private lateinit var handler: PlaylistsBackupHandler

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, TramaDatabase::class.java).build()
        handler = PlaylistsBackupHandler(database.playlistDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun playlist(id: Long = 0, name: String = "Mi lista") = PlaylistEntity(
        id = id,
        name = name,
        type = PlaylistType.XTREAM,
        createdAt = 1_700_000_000_000L,
        serverUrl = "http://example.com",
        username = "user",
        password = "pass",
        logoPriority = LogoPriority.PLAYLIST_FIRST
    )

    @Test
    fun exportThenRestorePreservesIdsAndContent() = runBlocking {
        val first = database.playlistDao().insert(playlist(name = "Primera"))
        val second = database.playlistDao().insert(playlist(name = "Segunda"))

        val exported = handler.export()
        assertEquals(2, exported.size)

        database.playlistDao().deleteAll()
        val validated = handler.validate(exported) as ValidationResult.Valid
        handler.restore(validated.value)

        val restoredIds = database.playlistDao().getAll().map { it.id }.toSet()
        assertEquals(setOf(first, second), restoredIds)
    }

    @Test
    fun validateRejectsUnknownType() = runBlocking {
        database.playlistDao().insert(playlist())
        val dto = handler.export().first().copy(type = "NOT_A_TYPE")

        val result = handler.validate(listOf(dto))

        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).errors.any { it.field.endsWith(".type") })
    }

    @Test
    fun validateRejectsDuplicateIds() = runBlocking {
        database.playlistDao().insert(playlist())
        val dto = handler.export().first()

        val result = handler.validate(listOf(dto, dto))

        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).errors.any { it.field == "id" })
    }

    @Test
    fun jsonRoundTripMatchesExported() = runBlocking {
        database.playlistDao().insert(playlist())
        val exported = handler.export()

        val result = PlaylistJson.deserialize(PlaylistJson.serialize(exported))

        assertTrue(result is ValidationResult.Valid)
        assertEquals(exported, (result as ValidationResult.Valid).value)
    }
}
