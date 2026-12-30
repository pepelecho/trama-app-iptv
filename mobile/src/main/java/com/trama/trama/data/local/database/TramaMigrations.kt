package com.trama.trama.data.local.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.trama.trama.data.analysis.CatalogTitleNormalizer

object TramaMigrations {

    val MIGRATION_8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS categories (
                    playlistId INTEGER NOT NULL,
                    kind TEXT NOT NULL,
                    categoryId TEXT NOT NULL,
                    categoryName TEXT NOT NULL,
                    sortOrder INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(playlistId, kind, categoryId)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_categories_playlistId_kind ON categories (playlistId, kind)"
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS vod_details (
                    playlistId INTEGER NOT NULL,
                    streamId TEXT NOT NULL,
                    title TEXT NOT NULL,
                    genre TEXT,
                    rating TEXT,
                    year TEXT,
                    duration TEXT,
                    director TEXT,
                    cast TEXT,
                    plot TEXT,
                    backdropUrl TEXT,
                    streamUrl TEXT,
                    fetchedAt INTEGER NOT NULL,
                    expiresAt INTEGER NOT NULL,
                    PRIMARY KEY(playlistId, streamId)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS series_details (
                    playlistId INTEGER NOT NULL,
                    seriesId TEXT NOT NULL,
                    title TEXT NOT NULL,
                    genre TEXT,
                    rating TEXT,
                    year TEXT,
                    director TEXT,
                    cast TEXT,
                    plot TEXT,
                    backdropUrl TEXT,
                    seasonCount INTEGER NOT NULL,
                    episodesJson TEXT NOT NULL,
                    fetchedAt INTEGER NOT NULL,
                    expiresAt INTEGER NOT NULL,
                    PRIMARY KEY(playlistId, seriesId)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE playlists
                ADD COLUMN catalogContentRevision INTEGER NOT NULL DEFAULT 0
                """.trimIndent()
            )
        }
    }

    val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            if (tableExists(db, "channels")) {
                rebuildCatalogTablesIfNeeded(db)
            } else {
                createCatalogTables(db)
            }
            createFtsTables(db)
            createEpgTables(db)
        }
    }

    /**
     * Repara bases migradas con SQL incompatible con el esquema Room (DEFAULT en columnas
     * con valor por defecto Kotlin, índices faltantes).
     */
    val MIGRATION_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            rebuildCatalogTablesIfNeeded(db)
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_episodes_playlistId_streamId ON episodes (playlistId, streamId)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_epg_channels_channelId ON epg_channels (channelId)"
            )
        }
    }

    /**
     * Repara las tablas virtuales FTS4 creadas por MIGRATION_9_10 con `content='tabla'`
     * (literal de string). Room siempre genera `content=`tabla`` (identificador con backticks)
     * para el argumento content= de las entidades @Fts4(contentEntity=...); aunque SQLite trata
     * ambas formas como equivalentes, la validación de esquema de Room compara el SQL crudo de
     * sqlite_master como texto, sin normalizar el tipo de comillas, y las considera distintas.
     * No se pierden datos: las tablas FTS externas no contienen los datos reales (viven en
     * movies/series/channels/epg_programmes), solo el índice de búsqueda.
     */
    val MIGRATION_11_12 = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS movies_fts")
            db.execSQL("DROP TABLE IF EXISTS series_fts")
            db.execSQL("DROP TABLE IF EXISTS channels_fts")
            db.execSQL("DROP TABLE IF EXISTS epg_programmes_fts")
            createFtsTables(db)
            createEpgProgrammesFtsTable(db)
        }
    }

    /**
     * Elimina la columna `contentCacheJson` — llevaba
     * mucho tiempo sin leerse ni escribirse de verdad (PLAYLIST_SELECT ya la sustituía por NULL
     * antes de esta migración). SQLite en versiones de Android antiguas no soporta
     * `ALTER TABLE ... DROP COLUMN` de forma fiable, así que se reconstruye la tabla igual que
     * ya hacía `rebuildCatalogTablesIfNeeded` para channels/movies/series/episodes: se
     * preservan explícitamente los valores de `id`, no se pierden referencias desde
     * categories/channels/movies/series (que guardan `playlistId` por valor, no por FK).
     */
    val MIGRATION_12_13 = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            rebuildTable(
                db = db,
                table = "playlists",
                createSql = """
                    CREATE TABLE playlists_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        type TEXT NOT NULL,
                        enabled INTEGER NOT NULL,
                        position INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        lastUpdate INTEGER,
                        expirationDate INTEGER,
                        serverUrl TEXT,
                        username TEXT,
                        password TEXT,
                        outputFormat TEXT,
                        m3uUrl TEXT,
                        epgUrl TEXT,
                        selectedCategories TEXT NOT NULL,
                        includeLive INTEGER NOT NULL,
                        includeTv INTEGER NOT NULL,
                        includeVod INTEGER NOT NULL,
                        catchupType TEXT NOT NULL,
                        catchupDurationDays INTEGER NOT NULL,
                        catchupOffsetSeconds INTEGER NOT NULL,
                        userAgent TEXT,
                        logoPriority TEXT NOT NULL,
                        autoUpdate INTEGER NOT NULL,
                        updateIntervalHours INTEGER,
                        catalogContentRevision INTEGER NOT NULL
                    )
                """.trimIndent(),
                copySql = """
                    INSERT INTO playlists_new (
                        id, name, type, enabled, position, createdAt, lastUpdate, expirationDate,
                        serverUrl, username, password, outputFormat, m3uUrl, epgUrl, selectedCategories,
                        includeLive, includeTv, includeVod, catchupType, catchupDurationDays,
                        catchupOffsetSeconds, userAgent, logoPriority, autoUpdate, updateIntervalHours,
                        catalogContentRevision
                    )
                    SELECT
                        id, name, type, enabled, position, createdAt, lastUpdate, expirationDate,
                        serverUrl, username, password, outputFormat, m3uUrl, epgUrl, selectedCategories,
                        includeLive, includeTv, includeVod, catchupType, catchupDurationDays,
                        catchupOffsetSeconds, userAgent, logoPriority, autoUpdate, updateIntervalHours,
                        catalogContentRevision
                    FROM playlists
                """.trimIndent(),
                indices = emptyList()
            )
        }
    }

    /**
     * Elimina `epg_programmes_fts`: la búsqueda EPG
     * ya no usa FTS4 — los tokens de FTS solo pueden igualar palabras completas o su prefijo,
     * no una subcadena arbitraria dentro de una palabra, así que no podían reproducir el mismo
     * criterio que el sistema antiguo (`EpgRoomEngine.searchPrograms` filtra en Kotlin sobre
     * los candidatos). Sin pérdida de datos: la tabla FTS solo contenía el índice de búsqueda,
     * nunca los datos reales (viven en `epg_programmes`).
     */
    val MIGRATION_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS epg_programmes_fts")
        }
    }

    /**
     * Añade `titleNormalized` a `epg_programmes`:
     * antes, la búsqueda EPG traía a Kotlin todos los programas retenidos de las
     * fuentes activas para filtrar por subcadena en memoria — con varios millones de registros
     * EPG, esa carga sin límite era el cuello de botella real. Con la columna precalculada, el
     * filtro y el `LIMIT` se resuelven en SQL. Las filas existentes quedan con `''` hasta el
     * siguiente refresco de esa fuente EPG (periódico de todos modos) — no rompe nada mientras
     * tanto, simplemente esa fuente no aparece en resultados de búsqueda hasta refrescarse.
     */
    val MIGRATION_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE epg_programmes ADD COLUMN titleNormalized TEXT NOT NULL DEFAULT ''")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_epg_programmes_sourceId_endTime_titleNormalized " +
                    "ON epg_programmes (sourceId, endTime, titleNormalized)"
            )
        }
    }

    /**
     * Añade `nameNormalized` a `movies`/`series`:
     * antes, enlazar los títulos de moda de TMDB con el catálogo local exigía
     * recorrer y materializar TODO el catálogo (películas y series) en memoria para construir
     * un índice de títulos — con 50.000 películas/series eso quedaba retenido en memoria toda
     * la sesión. Con la columna precalculada, cada título se busca con una consulta indexada.
     * Filas existentes quedan con `''` hasta el próximo refresco de esa playlist (no rompe
     * nada mientras tanto: simplemente esos ítems no se enlazan con TMDB hasta refrescarse).
     */
    val MIGRATION_15_16 = object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE movies ADD COLUMN nameNormalized TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE series ADD COLUMN nameNormalized TEXT NOT NULL DEFAULT ''")
            // Rellena las filas ya existentes: sin esto, `nameNormalized` se queda en '' hasta
            // el próximo análisis de cada playlist y TmdbCatalogMatcher.findByNormalizedName
            // no encuentra ninguna coincidencia mientras tanto (bug real detectado tras esta
            // migración).
            backfillNormalizedNames(db, table = "movies")
            backfillNormalizedNames(db, table = "series")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_movies_nameNormalized ON movies (nameNormalized)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_series_nameNormalized ON series (nameNormalized)")
        }
    }

    /**
     * Repara instalaciones que ya pasaron por `MIGRATION_15_16` antes de que rellenara
     * `nameNormalized` para las filas existentes (bug real: TMDB dejaba de encontrar
     * coincidencias con el catálogo local hasta el próximo análisis de cada playlist).
     * Idempotente: en una instalación que ya tuviera
     * `nameNormalized` bien calculado, recalcularlo no cambia nada.
     */
    val MIGRATION_16_17 = object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            backfillNormalizedNames(db, table = "movies")
            backfillNormalizedNames(db, table = "series")
        }
    }

    /**
     * Habilita retención histórica real de EPG (antes `EpgRoomMirror` borraba y reinsertaba
     * TODA la fuente en cada refresco, así que un programa que el proveedor dejaba de enviar
     * desaparecía de inmediato aunque siguiera dentro del período de retención configurado).
     *
     * `EpgProgrammeDao.insertAll` ya usaba `OnConflictStrategy.REPLACE`, pero sin una clave
     * única real nunca podía chocar (`rowId` autogenerado siempre es nuevo) — cada refresco
     * insertaba filas nuevas en vez de actualizar las existentes. `(sourceId, channelId,
     * startTime)` es la clave natural de un programa (un canal no emite dos programas
     * empezando en el mismo instante); convertir ese índice en único es lo que convierte el
     * `insertAll` en un upsert real.
     *
     * El `DELETE` previo elimina duplicados que pudiera haber bajo esa combinación (no debería
     * haberlos con el reemplazo total que se usaba hasta ahora, pero una fuente con `<programme>`
     * repetidos en el mismo XMLTV sí podía producirlos) — se queda con la fila de mayor `rowId`
     * (la más reciente), para no fallar al crear el índice único.
     */
    val MIGRATION_17_18 = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS index_epg_programmes_sourceId_channelId_startTime")
            db.execSQL(
                """
                DELETE FROM epg_programmes
                WHERE rowId NOT IN (
                    SELECT MAX(rowId) FROM epg_programmes GROUP BY sourceId, channelId, startTime
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_epg_programmes_sourceId_channelId_startTime " +
                    "ON epg_programmes (sourceId, channelId, startTime)"
            )
        }
    }

    /** Resolución persistida canal Trama -> canal EPG (ver EpgChannelResolutionEntity/Store):
     *  evita repetir el matching por alias en cada apertura de la guía. */
    val MIGRATION_18_19 = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS epg_channel_resolutions (
                    channelKey TEXT PRIMARY KEY NOT NULL,
                    playlistId INTEGER NOT NULL,
                    epgSourceId INTEGER,
                    epgChannelId TEXT,
                    matchInputKey TEXT NOT NULL,
                    indexRevision INTEGER NOT NULL,
                    resolvedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_epg_channel_resolutions_playlistId " +
                    "ON epg_channel_resolutions (playlistId)"
            )
        }
    }

    /**
     * Reestructuración de la guía, Etapa 1: tabla de staging de la ingesta EPG (ver
     * EpgProgrammeStagingEntity / EpgIngestPipeline). Únicamente ADITIVA: no toca
     * `epg_programmes` ni ninguna otra tabla. El DDL está calcado del que genera Room para la
     * entidad (nombres de índice incluidos) para que la validación de esquema al abrir la BD
     * coincida -- comprobado en `TramaMigration19To20Test`.
     */
    val MIGRATION_19_20 = object : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `epg_programmes_staging` (
                    `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `sourceId` INTEGER NOT NULL,
                    `ingestToken` INTEGER NOT NULL,
                    `channelId` TEXT NOT NULL,
                    `startTime` INTEGER NOT NULL,
                    `endTime` INTEGER NOT NULL,
                    `title` TEXT NOT NULL,
                    `description` TEXT,
                    `category` TEXT,
                    `titleNormalized` TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS " +
                    "`index_epg_programmes_staging_sourceId_ingestToken_channelId_startTime` " +
                    "ON `epg_programmes_staging` (`sourceId`, `ingestToken`, `channelId`, `startTime`)"
            )
        }
    }

    /**
     * Tráiler por id de YouTube: columna `youtubeTrailer` (nullable, sin default -- coincide con
     * lo que Room espera de un `String?`) en las dos cachés de detalles. ADITIVA. Además caduca
     * las filas ya guardadas: son solo caché (TTL 7 días) de get_vod_info / get_series_info y
     * se escribieron sin este campo; caducándolas, el tráiler directo funciona desde la primera
     * apertura en vez de esperar hasta una semana. No se pierde ningún dato del usuario.
     */
    val MIGRATION_20_21 = object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `vod_details` ADD COLUMN `youtubeTrailer` TEXT")
            db.execSQL("ALTER TABLE `series_details` ADD COLUMN `youtubeTrailer` TEXT")
            db.execSQL("UPDATE `vod_details` SET `expiresAt` = 0")
            db.execSQL("UPDATE `series_details` SET `expiresAt` = 0")
        }
    }

    private fun backfillNormalizedNames(db: SupportSQLiteDatabase, table: String) {
        val update = db.compileStatement("UPDATE $table SET nameNormalized = ? WHERE rowId = ?")
        db.query("SELECT rowId, name FROM $table").use { cursor ->
            val rowIdIndex = cursor.getColumnIndexOrThrow("rowId")
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                update.clearBindings()
                update.bindString(1, CatalogTitleNormalizer.normalize(cursor.getString(nameIndex).orEmpty()))
                update.bindLong(2, cursor.getLong(rowIdIndex))
                update.executeUpdateDelete()
            }
        }
    }

    private fun createCatalogTables(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS channels (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                playlistId INTEGER NOT NULL,
                streamId TEXT,
                name TEXT NOT NULL,
                categoryId TEXT,
                groupTitle TEXT,
                logo TEXT,
                url TEXT,
                tvgId TEXT,
                tvgName TEXT,
                listOrder INTEGER NOT NULL,
                catchupType TEXT,
                catchupDays TEXT,
                extraJson TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_channels_playlistId_categoryId ON channels (playlistId, categoryId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_channels_playlistId_streamId ON channels (playlistId, streamId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_channels_playlistId_listOrder ON channels (playlistId, listOrder)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS movies (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                playlistId INTEGER NOT NULL,
                streamId TEXT NOT NULL,
                name TEXT NOT NULL,
                categoryId TEXT,
                cover TEXT,
                backdrop TEXT,
                plot TEXT,
                genre TEXT,
                director TEXT,
                cast TEXT,
                rating TEXT,
                year TEXT,
                duration TEXT,
                added INTEGER NOT NULL,
                listOrder INTEGER NOT NULL,
                streamUrl TEXT,
                containerExtension TEXT,
                extraJson TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_movies_playlistId_categoryId_added ON movies (playlistId, categoryId, added)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_movies_playlistId_streamId ON movies (playlistId, streamId)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS series (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                playlistId INTEGER NOT NULL,
                seriesId TEXT NOT NULL,
                streamId TEXT,
                name TEXT NOT NULL,
                categoryId TEXT,
                cover TEXT,
                backdrop TEXT,
                plot TEXT,
                genre TEXT,
                director TEXT,
                cast TEXT,
                rating TEXT,
                year TEXT,
                added INTEGER NOT NULL,
                listOrder INTEGER NOT NULL,
                extraJson TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_series_playlistId_categoryId_added ON series (playlistId, categoryId, added)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_series_playlistId_seriesId ON series (playlistId, seriesId)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS episodes (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                playlistId INTEGER NOT NULL,
                seriesId TEXT NOT NULL,
                streamId TEXT,
                name TEXT NOT NULL,
                season INTEGER,
                episode INTEGER,
                title TEXT,
                cover TEXT,
                url TEXT,
                listOrder INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_episodes_playlistId_seriesId_season_episode ON episodes (playlistId, seriesId, season, episode)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_episodes_playlistId_streamId ON episodes (playlistId, streamId)")
    }

    private fun rebuildCatalogTablesIfNeeded(db: SupportSQLiteDatabase) {
        if (tableExists(db, "channels")) {
            rebuildTable(
                db = db,
                table = "channels",
                createSql = """
                    CREATE TABLE channels_new (
                        rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        playlistId INTEGER NOT NULL,
                        streamId TEXT,
                        name TEXT NOT NULL,
                        categoryId TEXT,
                        groupTitle TEXT,
                        logo TEXT,
                        url TEXT,
                        tvgId TEXT,
                        tvgName TEXT,
                        listOrder INTEGER NOT NULL,
                        catchupType TEXT,
                        catchupDays TEXT,
                        extraJson TEXT
                    )
                """.trimIndent(),
                copySql = """
                    INSERT INTO channels_new (
                        rowId, playlistId, streamId, name, categoryId, groupTitle, logo, url,
                        tvgId, tvgName, listOrder, catchupType, catchupDays, extraJson
                    )
                    SELECT rowId, playlistId, streamId, name, categoryId, groupTitle, logo, url,
                        tvgId, tvgName, listOrder, catchupType, catchupDays, extraJson
                    FROM channels
                """.trimIndent(),
                indices = listOf(
                    "CREATE INDEX IF NOT EXISTS index_channels_playlistId_categoryId ON channels (playlistId, categoryId)",
                    "CREATE INDEX IF NOT EXISTS index_channels_playlistId_streamId ON channels (playlistId, streamId)",
                    "CREATE INDEX IF NOT EXISTS index_channels_playlistId_listOrder ON channels (playlistId, listOrder)"
                )
            )
        }

        if (tableExists(db, "movies")) {
            rebuildTable(
                db = db,
                table = "movies",
                createSql = """
                    CREATE TABLE movies_new (
                        rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        playlistId INTEGER NOT NULL,
                        streamId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        categoryId TEXT,
                        cover TEXT,
                        backdrop TEXT,
                        plot TEXT,
                        genre TEXT,
                        director TEXT,
                        cast TEXT,
                        rating TEXT,
                        year TEXT,
                        duration TEXT,
                        added INTEGER NOT NULL,
                        listOrder INTEGER NOT NULL,
                        streamUrl TEXT,
                        containerExtension TEXT,
                        extraJson TEXT
                    )
                """.trimIndent(),
                copySql = """
                    INSERT INTO movies_new (
                        rowId, playlistId, streamId, name, categoryId, cover, backdrop, plot, genre,
                        director, "cast", rating, year, duration, added, listOrder, streamUrl,
                        containerExtension, extraJson
                    )
                    SELECT rowId, playlistId, streamId, name, categoryId, cover, backdrop, plot, genre,
                        director, "cast", rating, year, duration, added, listOrder, streamUrl,
                        containerExtension, extraJson
                    FROM movies
                """.trimIndent(),
                indices = listOf(
                    "CREATE INDEX IF NOT EXISTS index_movies_playlistId_categoryId_added ON movies (playlistId, categoryId, added)",
                    "CREATE INDEX IF NOT EXISTS index_movies_playlistId_streamId ON movies (playlistId, streamId)"
                )
            )
        }

        if (tableExists(db, "series")) {
            rebuildTable(
                db = db,
                table = "series",
                createSql = """
                    CREATE TABLE series_new (
                        rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        playlistId INTEGER NOT NULL,
                        seriesId TEXT NOT NULL,
                        streamId TEXT,
                        name TEXT NOT NULL,
                        categoryId TEXT,
                        cover TEXT,
                        backdrop TEXT,
                        plot TEXT,
                        genre TEXT,
                        director TEXT,
                        cast TEXT,
                        rating TEXT,
                        year TEXT,
                        added INTEGER NOT NULL,
                        listOrder INTEGER NOT NULL,
                        extraJson TEXT
                    )
                """.trimIndent(),
                copySql = """
                    INSERT INTO series_new (
                        rowId, playlistId, seriesId, streamId, name, categoryId, cover, backdrop,
                        plot, genre, director, "cast", rating, year, added, listOrder, extraJson
                    )
                    SELECT rowId, playlistId, seriesId, streamId, name, categoryId, cover, backdrop,
                        plot, genre, director, "cast", rating, year, added, listOrder, extraJson
                    FROM series
                """.trimIndent(),
                indices = listOf(
                    "CREATE INDEX IF NOT EXISTS index_series_playlistId_categoryId_added ON series (playlistId, categoryId, added)",
                    "CREATE INDEX IF NOT EXISTS index_series_playlistId_seriesId ON series (playlistId, seriesId)"
                )
            )
        }

        if (tableExists(db, "episodes")) {
            rebuildTable(
                db = db,
                table = "episodes",
                createSql = """
                    CREATE TABLE episodes_new (
                        rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        playlistId INTEGER NOT NULL,
                        seriesId TEXT NOT NULL,
                        streamId TEXT,
                        name TEXT NOT NULL,
                        season INTEGER,
                        episode INTEGER,
                        title TEXT,
                        cover TEXT,
                        url TEXT,
                        listOrder INTEGER NOT NULL
                    )
                """.trimIndent(),
                copySql = """
                    INSERT INTO episodes_new (
                        rowId, playlistId, seriesId, streamId, name, season, episode, title, cover, url, listOrder
                    )
                    SELECT rowId, playlistId, seriesId, streamId, name, season, episode, title, cover, url, listOrder
                    FROM episodes
                """.trimIndent(),
                indices = listOf(
                    "CREATE INDEX IF NOT EXISTS index_episodes_playlistId_seriesId_season_episode ON episodes (playlistId, seriesId, season, episode)",
                    "CREATE INDEX IF NOT EXISTS index_episodes_playlistId_streamId ON episodes (playlistId, streamId)"
                )
            )
        }
    }

    private fun rebuildTable(
        db: SupportSQLiteDatabase,
        table: String,
        createSql: String,
        copySql: String,
        indices: List<String>
    ) {
        db.execSQL(createSql)
        db.execSQL(copySql)
        db.execSQL("DROP TABLE $table")
        db.execSQL("ALTER TABLE ${table}_new RENAME TO $table")
        indices.forEach { db.execSQL(it) }
    }

    private fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean {
        db.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(table)
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun createFtsTables(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS movies_fts USING FTS4(
                name TEXT, plot TEXT, genre TEXT, director TEXT, cast TEXT,
                content=`movies`
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS series_fts USING FTS4(
                name TEXT, plot TEXT, genre TEXT, director TEXT, cast TEXT,
                content=`series`
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS channels_fts USING FTS4(
                name TEXT, tvgName TEXT, tvgId TEXT,
                content=`channels`
            )
            """.trimIndent()
        )
    }

    private fun createEpgTables(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS epg_channels (
                sourceId INTEGER NOT NULL,
                channelId TEXT NOT NULL,
                displayName TEXT NOT NULL,
                iconUrl TEXT,
                PRIMARY KEY(sourceId, channelId)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epg_channels_sourceId ON epg_channels (sourceId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epg_channels_channelId ON epg_channels (channelId)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS epg_aliases (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                sourceId INTEGER NOT NULL,
                channelId TEXT NOT NULL,
                aliasNormalized TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epg_aliases_sourceId_aliasNormalized ON epg_aliases (sourceId, aliasNormalized)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS epg_programmes (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                sourceId INTEGER NOT NULL,
                channelId TEXT NOT NULL,
                startTime INTEGER NOT NULL,
                endTime INTEGER NOT NULL,
                title TEXT NOT NULL,
                description TEXT,
                category TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epg_programmes_sourceId_channelId_startTime ON epg_programmes (sourceId, channelId, startTime)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epg_programmes_sourceId_startTime_endTime ON epg_programmes (sourceId, startTime, endTime)")

        createEpgProgrammesFtsTable(db)
    }

    private fun createEpgProgrammesFtsTable(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS epg_programmes_fts USING FTS4(
                title TEXT, description TEXT, category TEXT,
                content=`epg_programmes`
            )
            """.trimIndent()
        )
    }
}
