package com.trama.trama.data.local.database

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Prueba `MIGRATION_17_18` (retención histórica de EPG) directamente contra SQLite real, sin
 * pasar por `MigrationTestHelper` (el proyecto usa `exportSchema = false`, así que no hay JSON de
 * esquemas históricos que cargar). Se construye a mano una tabla `epg_programmes` con la forma
 * exacta que tenía en la versión 17 (ver `TramaMigrations.MIGRATION_14_15` y la creación original
 * de la tabla), se siembra con datos — incluidos duplicados bajo la futura clave natural — y se
 * ejecuta `TramaMigrations.MIGRATION_17_18.migrate(db)` sobre ella, tal cual haría Room en una
 * actualización real de la app.
 */
@RunWith(AndroidJUnit4::class)
class EpgMigration17To18Test {

    private var helper: SupportSQLiteOpenHelper? = null

    @After
    fun tearDown() {
        helper?.close()
    }

    private fun openV17Database(dbName: String): SupportSQLiteDatabase {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(dbName)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE epg_programmes (
                            rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            sourceId INTEGER NOT NULL,
                            channelId TEXT NOT NULL,
                            startTime INTEGER NOT NULL,
                            endTime INTEGER NOT NULL,
                            title TEXT NOT NULL,
                            description TEXT,
                            category TEXT,
                            titleNormalized TEXT NOT NULL DEFAULT ''
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        "CREATE INDEX index_epg_programmes_sourceId_channelId_startTime " +
                            "ON epg_programmes (sourceId, channelId, startTime)"
                    )
                    db.execSQL(
                        "CREATE INDEX index_epg_programmes_sourceId_startTime_endTime " +
                            "ON epg_programmes (sourceId, startTime, endTime)"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    // No se usa: el test crea directamente en v17 y llama a la migración a mano.
                }
            })
            .build()
        val created = FrameworkSQLiteOpenHelperFactory().create(configuration)
        helper = created
        return created.writableDatabase
    }

    private fun insertProgramme(
        db: SupportSQLiteDatabase,
        sourceId: Long,
        channelId: String,
        startTime: Long,
        endTime: Long,
        title: String
    ): Long {
        db.execSQL(
            "INSERT INTO epg_programmes (sourceId, channelId, startTime, endTime, title, titleNormalized) " +
                "VALUES ($sourceId, '$channelId', $startTime, $endTime, '$title', '${title.lowercase()}')"
        )
        return db.query("SELECT last_insert_rowid()").use { cursor ->
            cursor.moveToFirst()
            cursor.getLong(0)
        }
    }

    private fun countRows(db: SupportSQLiteDatabase): Int =
        db.query("SELECT COUNT(*) FROM epg_programmes").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun titleFor(db: SupportSQLiteDatabase, sourceId: Long, channelId: String, startTime: Long): String =
        db.query(
            "SELECT title FROM epg_programmes WHERE sourceId = $sourceId " +
                "AND channelId = '$channelId' AND startTime = $startTime"
        ).use { cursor ->
            assertTrue("Debe existir la fila esperada", cursor.moveToFirst())
            val title = cursor.getString(cursor.getColumnIndexOrThrow("title"))
            assertFalse("No debe haber más de una fila para esa clave", cursor.moveToNext())
            title
        }

    private fun isIndexUnique(db: SupportSQLiteDatabase, indexName: String): Boolean =
        db.query("PRAGMA index_list(epg_programmes)").use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            val uniqueIdx = cursor.getColumnIndexOrThrow("unique")
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIdx) == indexName) {
                    return cursor.getInt(uniqueIdx) == 1
                }
            }
            false
        }

    @Test
    fun migrationDedupesCreatesUniqueIndexAndKeepsValidHistoryIntact() {
        val db = openV17Database("epg_migration_17_18_test.db")

        // Fila válida, sin duplicar — no debe tocarse.
        insertProgramme(db, sourceId = 1, channelId = "ch1", startTime = 1_000L, endTime = 2_000L, title = "Unico")

        // Grupo duplicado bajo la misma futura clave natural (sourceId, channelId, startTime):
        // simula lo que el reemplazo total anterior podía dejar, o un XMLTV con <programme>
        // repetidos en el mismo documento.
        insertProgramme(db, sourceId = 1, channelId = "ch1", startTime = 5_000L, endTime = 6_000L, title = "DupViejo")
        val newestDuplicateRowId = insertProgramme(
            db, sourceId = 1, channelId = "ch1", startTime = 5_000L, endTime = 6_500L, title = "DupNuevo"
        )

        // Otra fuente con el mismo channelId+startTime que la fila única: la clave incluye
        // sourceId, así que no debe verse afectada ni confundida con ella.
        insertProgramme(db, sourceId = 2, channelId = "ch1", startTime = 1_000L, endTime = 2_000L, title = "OtraFuente")

        assertEquals(4, countRows(db))

        TramaMigrations.MIGRATION_17_18.migrate(db)

        // 1) No se pierde ninguna fila válida: solo desaparece la duplicada más antigua.
        assertEquals(
            "Solo debe eliminarse la fila duplicada más antigua del grupo",
            3,
            countRows(db)
        )

        // 2) La deduplicación conserva la fila correcta (la de mayor rowId = la más reciente).
        db.query(
            "SELECT rowId, title FROM epg_programmes WHERE sourceId = 1 AND channelId = 'ch1' AND startTime = 5000"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(newestDuplicateRowId, cursor.getLong(cursor.getColumnIndexOrThrow("rowId")))
            assertEquals("DupNuevo", cursor.getString(cursor.getColumnIndexOrThrow("title")))
            assertFalse("Debe quedar una única fila para esa clave", cursor.moveToNext())
        }

        // Las filas válidas no duplicadas sobreviven intactas, por fuente.
        assertEquals("Unico", titleFor(db, sourceId = 1, channelId = "ch1", startTime = 1_000L))
        assertEquals("OtraFuente", titleFor(db, sourceId = 2, channelId = "ch1", startTime = 1_000L))

        // 3) El índice queda como UNIQUE de verdad.
        assertTrue(
            "El índice (sourceId, channelId, startTime) debe quedar UNIQUE tras la migración",
            isIndexUnique(db, "index_epg_programmes_sourceId_channelId_startTime")
        )

        // Verificación funcional además de la de PRAGMA: insertar otra fila con la misma clave
        // natural debe fallar por violación de restricción única.
        val insertingDuplicateAfterMigrationThrows = runCatching {
            db.execSQL(
                "INSERT INTO epg_programmes (sourceId, channelId, startTime, endTime, title, titleNormalized) " +
                    "VALUES (1, 'ch1', 1000, 9999, 'Choque', 'choque')"
            )
        }.isFailure
        assertTrue(
            "Tras la migración, insertar una fila con la misma clave natural debe violar el índice único",
            insertingDuplicateAfterMigrationThrows
        )
    }

    @Test
    fun migrationIsNoOpSafeWhenThereAreNoDuplicates() {
        val db = openV17Database("epg_migration_17_18_no_dupes_test.db")

        insertProgramme(db, sourceId = 1, channelId = "ch1", startTime = 1_000L, endTime = 2_000L, title = "A")
        insertProgramme(db, sourceId = 1, channelId = "ch1", startTime = 5_000L, endTime = 6_000L, title = "B")
        insertProgramme(db, sourceId = 1, channelId = "ch2", startTime = 1_000L, endTime = 2_000L, title = "C")

        assertEquals(3, countRows(db))

        TramaMigrations.MIGRATION_17_18.migrate(db)

        assertEquals(
            "Sin duplicados previos, la migración no debe borrar ninguna fila histórica válida",
            3,
            countRows(db)
        )
        assertTrue(
            isIndexUnique(db, "index_epg_programmes_sourceId_channelId_startTime")
        )
    }
}
