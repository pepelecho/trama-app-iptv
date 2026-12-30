package com.trama.trama.data.epg

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import com.trama.trama.data.local.dao.EpgAliasDao
import com.trama.trama.data.local.dao.EpgChannelDao
import com.trama.trama.data.local.dao.EpgProgrammeDao
import com.trama.trama.data.local.dao.EpgProgrammeStagingDao
import com.trama.trama.data.local.entities.EpgAliasEntity
import com.trama.trama.data.local.entities.EpgChannelEntity
import com.trama.trama.data.local.entities.EpgProgrammeEntity
import com.trama.trama.data.local.entities.EpgProgrammeStagingEntity
import com.trama.trama.data.local.entities.EpgSourceEntity
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Base de datos de PRUEBAS con solo las entidades EPG (mismas clases que `TramaDatabase`): evita
 * arrastrar el catálogo completo (tablas FTS4 incluidas) a cada test de Room bajo Robolectric.
 * Las DAOs son las de producción, sin cambios.
 */
@Database(
    entities = [
        EpgChannelEntity::class,
        EpgAliasEntity::class,
        EpgProgrammeEntity::class,
        EpgProgrammeStagingEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class EpgTestDatabase : RoomDatabase() {
    abstract fun epgChannelDao(): EpgChannelDao
    abstract fun epgAliasDao(): EpgAliasDao
    abstract fun epgProgrammeDao(): EpgProgrammeDao
    abstract fun epgProgrammeStagingDao(): EpgProgrammeStagingDao
}

object EpgRoomTestSupport {

    fun newInMemoryDatabase(): EpgTestDatabase =
        Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            EpgTestDatabase::class.java
        )
            .allowMainThreadQueries()
            .build()

    val HOUR: Long = TimeUnit.HOURS.toMillis(1)
    val DAY: Long = TimeUnit.DAYS.toMillis(1)

    /** Instante fijo de referencia para todos los tests: 2026-09-09T12:00:00Z. */
    val NOW_MS: Long = Instant.parse("2026-09-09T12:00:00Z").toEpochMilli()

    private val XMLTV_TIME: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)

    fun xmltvTime(epochMs: Long): String = XMLTV_TIME.format(Instant.ofEpochMilli(epochMs)) + " +0000"

    fun programme(
        sourceId: Long,
        channelId: String,
        startMs: Long,
        endMs: Long,
        title: String = "P@$startMs"
    ) = EpgProgrammeEntity(
        sourceId = sourceId,
        channelId = channelId,
        startTime = startMs,
        endTime = endMs,
        title = title,
        description = null,
        category = null,
        titleNormalized = title.lowercase()
    )

    fun staged(
        sourceId: Long,
        ingestToken: Long,
        channelId: String,
        startMs: Long,
        endMs: Long,
        title: String = "S@$startMs"
    ) = EpgProgrammeStagingEntity(
        sourceId = sourceId,
        ingestToken = ingestToken,
        channelId = channelId,
        startTime = startMs,
        endTime = endMs,
        title = title,
        description = null,
        category = null,
        titleNormalized = title.lowercase()
    )

    fun source(
        id: Long,
        playlistId: Long = 1L,
        enabled: Boolean = true,
        url: String = "https://epg.example.test/$id.xml",
        retentionHours: Int = 7 * 24
    ) = EpgSourceEntity(
        id = id,
        playlistId = playlistId,
        name = "Fuente $id",
        url = url,
        enabled = enabled,
        cacheRetentionHours = retentionHours
    )

    /** XMLTV mínimo válido con los programas indicados como (canal, inicio, fin, título). */
    fun xmltv(
        channels: List<String>,
        programmes: List<ProgrammeSpec>
    ): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("<tv>\n")
        channels.forEach { id ->
            append("""  <channel id="$id"><display-name>$id</display-name></channel>""").append('\n')
        }
        programmes.forEach { p ->
            append("""  <programme start="${xmltvTime(p.startMs)}" stop="${xmltvTime(p.endMs)}" channel="${p.channelId}">""")
            append("<title>${p.title}</title>")
            append("</programme>\n")
        }
        append("</tv>\n")
    }

    data class ProgrammeSpec(val channelId: String, val startMs: Long, val endMs: Long, val title: String = "T@$startMs")
}
