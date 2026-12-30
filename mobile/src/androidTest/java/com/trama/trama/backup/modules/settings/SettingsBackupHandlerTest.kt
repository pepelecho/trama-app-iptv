package com.trama.trama.backup.modules.settings

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.database.UserSettingsDatabase
import com.trama.trama.data.local.entities.UserSettingsEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsBackupHandlerTest {

    private lateinit var database: UserSettingsDatabase
    private lateinit var handler: SettingsBackupHandler

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, UserSettingsDatabase::class.java).build()
        handler = SettingsBackupHandler(database.userSettingsDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun customEntity() = UserSettingsEntity(
        languageCode = "es",
        countryCode = "ES",
        lastChannelOnStart = true,
        confirmExitOnBack = false,
        userAgent = "Trama/1.0",
        udpProxy = null,
        recordingSmbHost = "192.168.1.10",
        recordingSmbUsername = "admin",
        recordingSmbPassword = "secret",
        parentalControlEnabled = true,
        parentalPin = "1234",
        parentalBlockedChannelsJson = """{"channels":["a","b"]}"""
    )

    @Test
    fun exportThenRestoreReproducesOriginalRowExactly() = runBlocking {
        val original = customEntity()
        database.userSettingsDao().upsert(original)

        val exported = handler.export()
        val validated = handler.validate(exported)
        assertTrue(validated is ValidationResult.Valid)

        database.userSettingsDao().upsert(customEntity().copy(languageCode = "en", countryCode = "US"))
        handler.restore((validated as ValidationResult.Valid).value)

        val restored = database.userSettingsDao().get()
        assertEquals(original, restored)
    }

    @Test
    fun exportWithoutInitializedSettingsThrows() = runBlocking {
        var threw = false
        try {
            handler.export()
        } catch (e: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun validateRejectsUnknownEnumValue() = runBlocking {
        database.userSettingsDao().upsert(customEntity())
        val dto = handler.export().copy(videoDecoderMode = "not-a-real-mode")

        val result = handler.validate(dto)

        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).errors.any { it.field == "videoDecoderMode" })
    }

    @Test
    fun validateRejectsMalformedParentalBlockedChannelsJson() = runBlocking {
        database.userSettingsDao().upsert(customEntity())
        val dto = handler.export().copy(parentalBlockedChannelsJson = "{not valid json")

        val result = handler.validate(dto)

        assertTrue(result is ValidationResult.Invalid)
        assertTrue(
            (result as ValidationResult.Invalid).errors.any { it.field == "parentalBlockedChannelsJson" }
        )
    }

    @Test
    fun validateRejectsOutOfRangeRetryAttempts() = runBlocking {
        database.userSettingsDao().upsert(customEntity())
        val dto = handler.export().copy(liveReconnectMaxAttempts = 999)

        val result = handler.validate(dto)

        assertTrue(result is ValidationResult.Invalid)
        assertTrue(
            (result as ValidationResult.Invalid).errors.any { it.field == "liveReconnectMaxAttempts" }
        )
    }

    @Test
    fun jsonRoundTripThroughSerializeAndDeserializeMatchesExported() = runBlocking {
        database.userSettingsDao().upsert(customEntity())
        val exported = handler.export()

        val json = SettingsJson.serialize(exported)
        val result = SettingsJson.deserialize(json)

        assertTrue(result is ValidationResult.Valid)
        assertEquals(exported, (result as ValidationResult.Valid).value)
    }
}
