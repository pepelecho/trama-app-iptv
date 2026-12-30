package com.trama.trama.backup.pipeline

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.trama.trama.backup.BackupManager
import com.trama.trama.backup.modules.mylist.MyListBackupHandler
import com.trama.trama.backup.modules.playlists.PlaylistsBackupHandler
import com.trama.trama.backup.modules.settings.SettingsBackupHandler
import com.trama.trama.backup.modules.sports.SportsConfigBackupHandler
import com.trama.trama.backup.modules.watchhistory.WatchHistoryBackupHandler
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.local.database.UserSettingsDatabase
import com.trama.trama.data.local.entities.MyListEntryEntity
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.entities.UserSettingsEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.MyListEntryType
import com.trama.trama.data.local.enums.PlaylistType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupPipelineTest {

    private lateinit var tramaDb: TramaDatabase
    private lateinit var userSettingsDb: UserSettingsDatabase
    private lateinit var backupManager: BackupManager

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        tramaDb = Room.inMemoryDatabaseBuilder(context, TramaDatabase::class.java).build()
        userSettingsDb = Room.inMemoryDatabaseBuilder(context, UserSettingsDatabase::class.java).build()
        backupManager = BackupManager(
            moduleHandlers = listOf(
                SettingsBackupHandler(userSettingsDb.userSettingsDao()),
                PlaylistsBackupHandler(tramaDb.playlistDao()),
                MyListBackupHandler(userSettingsDb.myListDao()),
                WatchHistoryBackupHandler(userSettingsDb.watchHistoryDao()),
                SportsConfigBackupHandler(userSettingsDb.sportsConfigDao())
            ),
            tramaVersionName = "1.0.0-test",
            tramaDatabase = tramaDb,
            userSettingsDatabase = userSettingsDb
        )
    }

    @After
    fun tearDown() {
        tramaDb.close()
        userSettingsDb.close()
    }

    private suspend fun seedData(): Long {
        userSettingsDb.userSettingsDao().upsert(
            UserSettingsEntity(
                languageCode = "es",
                countryCode = "ES",
                lastChannelOnStart = true,
                confirmExitOnBack = false,
                userAgent = null,
                udpProxy = null
            )
        )
        val playlistId = tramaDb.playlistDao().insert(
            PlaylistEntity(
                name = "Mi playlist",
                type = PlaylistType.XTREAM,
                createdAt = 1_700_000_000_000L,
                serverUrl = "http://example.com",
                username = "user",
                password = "pass",
                logoPriority = LogoPriority.PLAYLIST_FIRST
            )
        )
        userSettingsDb.myListDao().upsert(
            MyListEntryEntity(
                entryType = MyListEntryType.MOVIE,
                itemKey = "MOVIE:1:$playlistId",
                payloadJson = """{"id":"1","playlistId":$playlistId}""",
                addedAt = 1_700_000_000_000L
            )
        )
        return playlistId
    }

    private suspend fun clearAllTables() {
        tramaDb.playlistDao().deleteAll()
        userSettingsDb.myListDao().deleteAll()
        userSettingsDb.watchHistoryDao().deleteAll()
    }

    @Test
    fun fullRoundTripRestoresEverything() = runBlocking {
        val playlistId = seedData()

        val bytes = backupManager.createBackup()
        clearAllTables()

        val result = backupManager.readBackup(bytes)
        assertTrue(result is BackupReadResult.Success)
        val success = result as BackupReadResult.Success

        backupManager.restoreBackup(success.moduleData)

        val restoredPlaylists = tramaDb.playlistDao().getAll()
        assertEquals(1, restoredPlaylists.size)
        assertEquals(playlistId, restoredPlaylists.first().id)

        val restoredSettings = userSettingsDb.userSettingsDao().get()
        assertEquals("es", restoredSettings?.languageCode)

        val restoredMyList = userSettingsDb.myListDao().getAll()
        assertEquals(1, restoredMyList.size)
        assertEquals("MOVIE:1:$playlistId", restoredMyList.first().itemKey)
    }

    @Test
    fun tamperedByteIsRejectedWithoutRestoringAnything() = runBlocking {
        seedData()
        val bytes = backupManager.createBackup()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte()

        val result = backupManager.readBackup(bytes)

        assertTrue(result is BackupReadResult.Rejected)
        assertEquals(BackupRejectionCode.INTEGRITY_CHECK_FAILED, (result as BackupReadResult.Rejected).code)
    }

    @Test
    fun garbageBytesAreRejected() {
        val result = backupManager.readBackup(ByteArray(50) { it.toByte() })

        assertTrue(result is BackupReadResult.Rejected)
    }

    @Test
    fun selectiveRestoreOnlyTouchesRequestedModule() = runBlocking {
        seedData()
        val bytes = backupManager.createBackup()
        clearAllTables()
        userSettingsDb.userSettingsDao().upsert(
            UserSettingsEntity(
                languageCode = "en",
                countryCode = "US",
                lastChannelOnStart = false,
                confirmExitOnBack = false,
                userAgent = null,
                udpProxy = null
            )
        )

        val result = backupManager.readBackup(bytes) as BackupReadResult.Success
        backupManager.restoreBackup(result.moduleData, moduleIdsToRestore = setOf("settings"))

        assertEquals("es", userSettingsDb.userSettingsDao().get()?.languageCode)
        assertEquals(0, tramaDb.playlistDao().getAll().size)
        assertEquals(0, userSettingsDb.myListDao().getAll().size)
    }
}
