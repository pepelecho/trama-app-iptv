package com.trama.trama.backup.modules.sports

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.database.UserSettingsDatabase
import com.trama.trama.data.local.entities.SportsCacheMetaEntity
import com.trama.trama.data.local.entities.SportsFeaturedRuleEntity
import com.trama.trama.data.local.entities.SportsFilterSportEntity
import com.trama.trama.data.local.entities.SportsSportPriorityEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SportsConfigBackupHandlerTest {

    private lateinit var database: UserSettingsDatabase
    private lateinit var handler: SportsConfigBackupHandler

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, UserSettingsDatabase::class.java).build()
        handler = SportsConfigBackupHandler(database.sportsConfigDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seed() {
        database.sportsConfigDao().insertSportPriorities(listOf(SportsSportPriorityEntity("Fútbol", 0)))
        database.sportsConfigDao().insertFilterSports(listOf(SportsFilterSportEntity("Fútbol", 0)))
        database.sportsConfigDao().insertFeaturedRules(
            listOf(
                SportsFeaturedRuleEntity(
                    id = "rule-1",
                    deporte = "Fútbol",
                    torneo = "Champions",
                    evento = "",
                    excluirJuveniles = true,
                    excluirFemeninos = false,
                    terminaConInferior = false,
                    sortOrder = 0
                )
            )
        )
        database.sportsConfigDao().upsertCacheMeta(
            SportsCacheMetaEntity(
                eventsFetchedAt = 123456789L,
                teamsFetchedAt = 987654321L,
                eventsEnabled = true,
                teamsEnabled = false,
                selectedChannelsJson = """{"channels":["a","b"]}""",
                featuredAutoRemindersEnabled = true
            )
        )
    }

    @Test
    fun exportThenRestoreReproducesConfigAndResetsFetchTimestamps() = runBlocking {
        seed()

        val exported = handler.export()
        val validated = handler.validate(exported) as ValidationResult.Valid

        database.sportsConfigDao().deleteSportPriorities()
        database.sportsConfigDao().deleteFilterSports()
        database.sportsConfigDao().deleteFeaturedRules()

        handler.restore(validated.value)

        assertEquals(listOf("Fútbol"), database.sportsConfigDao().getSportPriorities().map { it.sportName })
        assertEquals(listOf("Fútbol"), database.sportsConfigDao().getFilterSports().map { it.sportName })
        assertEquals(listOf("rule-1"), database.sportsConfigDao().getFeaturedRules().map { it.id })

        val restoredMeta = database.sportsConfigDao().getCacheMeta()!!
        assertEquals(0L, restoredMeta.eventsFetchedAt)
        assertEquals(0L, restoredMeta.teamsFetchedAt)
        assertEquals(true, restoredMeta.eventsEnabled)
        assertEquals(false, restoredMeta.teamsEnabled)
        assertEquals("""{"channels":["a","b"]}""", restoredMeta.selectedChannelsJson)
    }

    @Test
    fun validateRejectsMalformedSelectedChannelsJson() = runBlocking {
        seed()
        val dto = handler.export().let { it.copy(cacheConfig = it.cacheConfig.copy(selectedChannelsJson = "not json")) }

        val result = handler.validate(dto)

        assertTrue(result is ValidationResult.Invalid)
        assertTrue(
            (result as ValidationResult.Invalid).errors.any { it.field == "cacheConfig.selectedChannelsJson" }
        )
    }

    @Test
    fun validateRejectsDuplicatePriorityNames() = runBlocking {
        seed()
        val exported = handler.export()
        val dto = exported.copy(priorities = exported.priorities + exported.priorities)

        val result = handler.validate(dto)

        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).errors.any { it.field == "priorities" })
    }

    @Test
    fun jsonRoundTripMatchesExported() = runBlocking {
        seed()
        val exported = handler.export()

        val result = SportsConfigJson.deserialize(SportsConfigJson.serialize(exported))

        assertTrue(result is ValidationResult.Valid)
        assertEquals(exported, (result as ValidationResult.Valid).value)
    }
}
