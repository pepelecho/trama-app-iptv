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
 * Gestor de archivos unificado: la migración 35→36 crea `smb_servers` con el mismo esquema que Room
 * genera de cero y convierte el servidor SMB único de los ajustes en el primer servidor de la
 * lista (con el nombre «SMB»), sin tocar las columnas antiguas.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class UserSettingsMigration35To36Test {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun schemaOf(db: SupportSQLiteDatabase, table: String): Set<String> {
        val rows = mutableSetOf<String>()
        db.query("SELECT type, sql FROM sqlite_master WHERE tbl_name = ? AND sql IS NOT NULL", arrayOf(table)).use { c ->
            while (c.moveToNext()) rows += c.getString(0) + ": " + normalize(c.getString(1))
        }
        return rows
    }

    private fun normalize(sql: String): String =
        sql.replace("`", "")
            .split(Regex("\\s+"))
            .joinToString(" ")
            .replace(" (", "(")
            .replace("( ", "(")
            .replace(" )", ")")
            .replace(", ", ",")
            .trim()

    private fun withEmptyDb(block: (SupportSQLiteDatabase) -> Unit) {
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
            block(helper.writableDatabase)
        } finally {
            helper.close()
        }
    }

    private fun createSettingsTable(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE user_settings(id INTEGER PRIMARY KEY NOT NULL, recordingSmbHost TEXT, " +
                "recordingSmbShare TEXT, recordingSmbUsername TEXT, recordingSmbPassword TEXT)"
        )
    }

    @Test
    fun `la migracion crea el mismo esquema que Room genera de cero`() {
        val fresh = Room.inMemoryDatabaseBuilder(context, UserSettingsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val expected = try {
            schemaOf(fresh.openHelper.writableDatabase, "smb_servers")
        } finally {
            fresh.close()
        }
        assertTrue("Room no generó smb_servers", expected.any { it.startsWith("table:") })

        withEmptyDb { db ->
            createSettingsTable(db)
            UserSettingsMigrations.MIGRATION_35_36.migrate(db)
            assertEquals(expected, schemaOf(db, "smb_servers"))
        }
    }

    @Test
    fun `el servidor unico de los ajustes pasa a ser el primero de la lista`() {
        withEmptyDb { db ->
            createSettingsTable(db)
            db.execSQL(
                "INSERT INTO user_settings(id, recordingSmbHost, recordingSmbShare, recordingSmbUsername, recordingSmbPassword) " +
                    "VALUES(1, '192.168.1.30', 'SAMBA', 'usuario', 'clave')"
            )
            UserSettingsMigrations.MIGRATION_35_36.migrate(db)
            db.query("SELECT name, host, share, username, password FROM smb_servers").use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals("SMB", c.getString(0))
                assertEquals("192.168.1.30", c.getString(1))
                assertEquals("SAMBA", c.getString(2))
                assertEquals("usuario", c.getString(3))
                assertEquals("clave", c.getString(4))
            }
        }
    }

    @Test
    fun `sin servidor configurado la lista queda vacia`() {
        withEmptyDb { db ->
            createSettingsTable(db)
            db.execSQL("INSERT INTO user_settings(id) VALUES(1)")
            UserSettingsMigrations.MIGRATION_35_36.migrate(db)
            db.query("SELECT COUNT(*) FROM smb_servers").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }
}
