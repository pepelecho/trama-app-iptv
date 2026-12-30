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
 * Reestructuración de la guía, Etapa 1: la migración 19→20 es aditiva y produce EXACTAMENTE el
 * esquema que Room espera para `epg_programmes_staging` (`exportSchema = false`, así que no hay
 * JSON con el que usar `MigrationTestHelper`): se compara `sqlite_master` tras aplicar la
 * migración sobre una BD vacía con el que Room crea de cero para la versión 20.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TramaMigration19To20Test {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun schemaOf(db: SupportSQLiteDatabase, table: String): Set<String> {
        val rows = mutableSetOf<String>()
        db.query("SELECT type, sql FROM sqlite_master WHERE tbl_name = ? AND sql IS NOT NULL", arrayOf(table)).use { cursor ->
            while (cursor.moveToNext()) {
                rows += cursor.getString(0) + ": " + normalize(cursor.getString(1))
            }
        }
        return rows
    }

    private fun normalize(sql: String): String = sql
        .replace("`", "")
        .replace(Regex("\\s+"), " ")
        .replace(" (", "(")
        .replace("( ", "(")
        .replace(" )", ")")
        .replace(", ", ",")
        .trim()

    @Test
    fun `la migración crea el mismo esquema de staging que Room genera de cero`() {
        val fresh = Room.inMemoryDatabaseBuilder(context, TramaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val expected = try {
            fresh.openHelper.writableDatabase.let { schemaOf(it, "epg_programmes_staging") }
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
        val migrated = try {
            val db = helper.writableDatabase
            TramaMigrations.MIGRATION_19_20.migrate(db)
            schemaOf(db, "epg_programmes_staging")
        } finally {
            helper.close()
        }

        assertTrue("Room no generó la tabla de staging", expected.any { it.startsWith("table:") })
        assertTrue("Room no generó el índice único de staging", expected.any { it.startsWith("index:") && it.contains("UNIQUE") })
        assertEquals(expected, migrated)
    }

    @Test
    fun `la migración es aditiva e idempotente - no toca otras tablas y puede repetirse`() {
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
            db.execSQL("CREATE TABLE epg_programmes (rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sourceId INTEGER NOT NULL)")
            db.execSQL("INSERT INTO epg_programmes (sourceId) VALUES (7)")
            val before = schemaOf(db, "epg_programmes")

            TramaMigrations.MIGRATION_19_20.migrate(db)
            TramaMigrations.MIGRATION_19_20.migrate(db)

            assertEquals(before, schemaOf(db, "epg_programmes"))
            db.query("SELECT COUNT(*) FROM epg_programmes").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM epg_programmes_staging").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        } finally {
            helper.close()
        }
    }
}
