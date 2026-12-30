package com.trama.trama.backup.modules.mylist

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.database.UserSettingsDatabase
import com.trama.trama.data.local.entities.MyListEntryEntity
import com.trama.trama.data.local.enums.MyListEntryType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MyListBackupHandlerTest {

    private lateinit var database: UserSettingsDatabase
    private lateinit var handler: MyListBackupHandler

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, UserSettingsDatabase::class.java).build()
        handler = MyListBackupHandler(database.myListDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun entry(itemKey: String, type: MyListEntryType = MyListEntryType.MOVIE) = MyListEntryEntity(
        entryType = type,
        itemKey = itemKey,
        payloadJson = """{"id":"$itemKey","playlistId":1}""",
        addedAt = 1_700_000_000_000L
    )

    @Test
    fun exportThenRestoreReproducesEntriesByItemKey() = runBlocking {
        database.myListDao().upsert(entry("MOVIE:1:1"))
        database.myListDao().upsert(entry("REMINDER:TV:100", MyListEntryType.REMINDER))

        val exported = handler.export()
        assertEquals(2, exported.size)

        database.myListDao().deleteAll()
        val validated = handler.validate(exported) as ValidationResult.Valid
        handler.restore(validated.value)

        val restoredKeys = database.myListDao().getAll().map { it.itemKey }.toSet()
        assertEquals(setOf("MOVIE:1:1", "REMINDER:TV:100"), restoredKeys)
    }

    @Test
    fun validateRejectsUnknownEntryType() = runBlocking {
        database.myListDao().upsert(entry("MOVIE:1:1"))
        val dto = handler.export().first().copy(entryType = "NOT_A_TYPE")

        val result = handler.validate(listOf(dto))

        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).errors.any { it.field.endsWith(".entryType") })
    }

    @Test
    fun validateRejectsMalformedPayloadJson() = runBlocking {
        database.myListDao().upsert(entry("MOVIE:1:1"))
        val dto = handler.export().first().copy(payloadJson = "not json")

        val result = handler.validate(listOf(dto))

        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).errors.any { it.field.endsWith(".payloadJson") })
    }

    @Test
    fun validateRejectsDuplicateItemKeys() = runBlocking {
        database.myListDao().upsert(entry("MOVIE:1:1"))
        val dto = handler.export().first()

        val result = handler.validate(listOf(dto, dto))

        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).errors.any { it.field == "itemKey" })
    }

    @Test
    fun jsonRoundTripMatchesExported() = runBlocking {
        database.myListDao().upsert(entry("MOVIE:1:1"))
        val exported = handler.export()

        val result = MyListJson.deserialize(MyListJson.serialize(exported))

        assertTrue(result is ValidationResult.Valid)
        assertEquals(exported, (result as ValidationResult.Valid).value)
    }
}
