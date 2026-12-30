package com.trama.trama.data.local.database

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Migración 20→21 (columna `youtubeTrailer` en las cachés de detalles). La BD usa
 * `fallbackToDestructiveMigration`: si el resultado no coincidiera con lo que Room valida, se
 * BORRARÍA la base de datos del usuario (listas incluidas). Room valida por columnas (TableInfo),
 * no por el texto del CREATE, así que se compara `PRAGMA table_info` -- un ALTER TABLE añade la
 * columna al final y el orden difiere del de la entidad, lo cual es válido.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TramaMigration20To21Test {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val tables = listOf("vod_details", "series_details")

    /** (nombre, tipo, notNull, default, posición en la PK) de cada columna, sin orden. */
    private fun columnsOf(db: SupportSQLiteDatabase, table: String): Set<String> {
        val columns = mutableSetOf<String>()
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            while (cursor.moveToNext()) {
                columns += listOf(
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getInt(3).toString(),
                    if (cursor.isNull(4)) "null" else cursor.getString(4),
                    cursor.getInt(5).toString()
                ).joinToString("|")
            }
        }
        return columns
    }

    private fun createSqlOf(db: SupportSQLiteDatabase, table: String): String =
        db.query("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use {
            assertTrue("Room no generó la tabla $table", it.moveToFirst())
            it.getString(0)
        }

    @Test
    fun `tras migrar, las columnas coinciden con las que Room genera de cero y la cache caduca`() {
        val fresh = Room.inMemoryDatabaseBuilder(context, TramaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val expectedColumns: Map<String, Set<String>>
        val v21CreateSql: Map<String, String>
        try {
            val db = fresh.openHelper.writableDatabase
            expectedColumns = tables.associateWith { columnsOf(db, it) }
            v21CreateSql = tables.associateWith { createSqlOf(db, it) }
        } finally {
            fresh.close()
        }

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            // Esquema v20 = el de v21 sin la columna nueva.
            tables.forEach { table ->
                val v20Sql = v21CreateSql.getValue(table).replace(Regex("`youtubeTrailer` TEXT,\\s*"), "")
                assertTrue("no se pudo derivar el esquema v20 de $table", "youtubeTrailer" !in v20Sql)
                db.execSQL(v20Sql)
            }
            db.execSQL(
                "INSERT INTO vod_details (playlistId, streamId, title, fetchedAt, expiresAt) " +
                    "VALUES (1, '42', 'Peli', 1000, 9999999999999)"
            )

            TramaMigrations.MIGRATION_20_21.migrate(db)

            tables.forEach { table ->
                assertEquals("columnas de $table", expectedColumns.getValue(table), columnsOf(db, table))
            }
            db.query("SELECT title, expiresAt, youtubeTrailer FROM vod_details").use {
                assertTrue(it.moveToFirst())
                assertEquals("Peli", it.getString(0))
                assertEquals(0L, it.getLong(1))
                assertTrue(it.isNull(2))
            }
        } finally {
            helper.close()
        }
    }
}
