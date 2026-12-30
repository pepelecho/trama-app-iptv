package com.trama.trama.data.local.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType

object UserSettingsMigrations {

    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS my_list_entries (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    entryType TEXT NOT NULL,
                    itemKey TEXT NOT NULL,
                    payloadJson TEXT NOT NULL,
                    addedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_my_list_entries_itemKey ON my_list_entries (itemKey)"
            )
        }
    }

    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS watch_history_entries (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    itemKey TEXT NOT NULL,
                    payloadJson TEXT NOT NULL,
                    watchedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_watch_history_entries_itemKey ON watch_history_entries (itemKey)"
            )
        }
    }

    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN playbackBufferMode TEXT NOT NULL DEFAULT 'instant'
                """.trimIndent()
            )
        }
    }

    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN defaultAspectRatio TEXT NOT NULL DEFAULT 'original'
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN liveReconnectMode TEXT NOT NULL DEFAULT 'normal'
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN networkTimeoutMode TEXT NOT NULL DEFAULT 'normal'
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN resumeVodPlayback INTEGER NOT NULL DEFAULT 1
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN liveFastZap INTEGER NOT NULL DEFAULT 1
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN useGlobalUserAgentForVod INTEGER NOT NULL DEFAULT 0
                """.trimIndent()
            )
        }
    }

    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                UPDATE user_settings
                SET playbackBufferMode = 'balanced'
                WHERE playbackBufferMode = 'instant'
                """.trimIndent()
            )
            db.execSQL(
                """
                UPDATE user_settings
                SET useGlobalUserAgentForVod = 0
                """.trimIndent()
            )
        }
    }

    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN playerEngineType TEXT NOT NULL DEFAULT 'auto'
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN videoRenderEngine TEXT NOT NULL DEFAULT 'surface_view'
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN keepScreenOn INTEGER NOT NULL DEFAULT 1
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN autoRetryChannels INTEGER NOT NULL DEFAULT 1
                """.trimIndent()
            )
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN externalPlayerMode TEXT NOT NULL DEFAULT 'no'
                """.trimIndent()
            )
            db.execSQL(
                """
                UPDATE user_settings
                SET playbackBufferMode = 'none'
                WHERE playbackBufferMode = 'instant'
                """.trimIndent()
            )
            db.execSQL(
                """
                UPDATE user_settings
                SET playbackBufferMode = 'medium'
                WHERE playbackBufferMode = 'balanced'
                """.trimIndent()
            )
            db.execSQL(
                """
                UPDATE user_settings
                SET playbackBufferMode = 'large'
                WHERE playbackBufferMode = 'stable'
                """.trimIndent()
            )
        }
    }

    val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                UPDATE user_settings
                SET playbackBufferMode = 'small'
                WHERE playbackBufferMode = 'none'
                """.trimIndent()
            )
        }
    }

    val MIGRATION_8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN liveReconnectMaxAttempts INTEGER NOT NULL DEFAULT 3
                """.trimIndent()
            )
            // V-6: 'media3' se conserva (el usuario ya puede elegir el motor Media3 desde
            // Ajustes → Reproducción). Antes se reescribía a 'libvlc' junto con los perfiles
            // heredados 'auto'/'ffmpeg'; ahora solo esos dos se normalizan.
            db.execSQL(
                """
                UPDATE user_settings
                SET playerEngineType = 'libvlc'
                WHERE playerEngineType IN ('auto', 'ffmpeg')
                """.trimIndent()
            )
        }
    }

    val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                UPDATE user_settings
                SET playerEngineType = 'ffmpeg'
                WHERE playerEngineType = 'libvlc'
                """.trimIndent()
            )
        }
    }

    val MIGRATION_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_events (
                    id INTEGER NOT NULL PRIMARY KEY,
                    evento TEXT NOT NULL,
                    liga TEXT NOT NULL,
                    deporte TEXT NOT NULL,
                    canal TEXT NOT NULL,
                    fechaInicio TEXT NOT NULL,
                    fechaFin TEXT NOT NULL,
                    timezone TEXT NOT NULL,
                    idTopic TEXT,
                    fetchedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_leagues (
                    id TEXT NOT NULL PRIMARY KEY,
                    nombre TEXT NOT NULL,
                    imagen TEXT,
                    equipo TEXT NOT NULL,
                    deporteJson TEXT NOT NULL,
                    ligaIdsJson TEXT NOT NULL,
                    traducirA TEXT NOT NULL,
                    fetchedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_sports_leagues_nombre ON sports_leagues (nombre)"
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_teams (
                    id TEXT NOT NULL PRIMARY KEY,
                    nombre TEXT NOT NULL,
                    imagen TEXT,
                    equipo TEXT NOT NULL,
                    deporteJson TEXT NOT NULL,
                    ligaIdsJson TEXT NOT NULL,
                    traducirA TEXT NOT NULL,
                    fetchedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_sports_teams_nombre ON sports_teams (nombre)"
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_sport_priorities (
                    sportName TEXT NOT NULL PRIMARY KEY,
                    sortOrder INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_featured_rules (
                    id TEXT NOT NULL PRIMARY KEY,
                    deporte TEXT NOT NULL,
                    torneo TEXT NOT NULL,
                    evento TEXT NOT NULL,
                    excluirJuveniles INTEGER NOT NULL,
                    excluirFemeninos INTEGER NOT NULL,
                    terminaConInferior INTEGER NOT NULL,
                    sortOrder INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_cache_meta (
                    id INTEGER NOT NULL PRIMARY KEY,
                    eventsFetchedAt INTEGER NOT NULL,
                    teamsFetchedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    val MIGRATION_11_12 = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS sports_teams")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_teams (
                    storageId TEXT NOT NULL PRIMARY KEY,
                    apiId TEXT NOT NULL,
                    nombre TEXT NOT NULL,
                    imagen TEXT,
                    equipo TEXT NOT NULL,
                    deporteJson TEXT NOT NULL,
                    ligaIdsJson TEXT NOT NULL,
                    traducirA TEXT NOT NULL,
                    fetchedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_sports_teams_nombre ON sports_teams (nombre)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_sports_teams_apiId ON sports_teams (apiId)"
            )
        }
    }

    val MIGRATION_12_13 = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sports_filter_sports (
                    sportName TEXT NOT NULL PRIMARY KEY,
                    sortOrder INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    val MIGRATION_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE sports_cache_meta ADD COLUMN eventsEnabled INTEGER NOT NULL DEFAULT 1"
            )
        }
    }

    val MIGRATION_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE sports_cache_meta ADD COLUMN teamsEnabled INTEGER NOT NULL DEFAULT 1"
            )
        }
    }

    val MIGRATION_15_16 = object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE sports_cache_meta ADD COLUMN selectedChannelsJson TEXT NOT NULL DEFAULT ''"
            )
        }
    }

    val MIGRATION_16_17 = object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN programReminderMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_PROGRAM_REMINDER_MINUTES}"
            )
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN eventReminderMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_EVENT_REMINDER_MINUTES}"
            )
        }
    }

    val MIGRATION_17_18 = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE sports_cache_meta ADD COLUMN featuredAutoRemindersEnabled INTEGER NOT NULL DEFAULT 1"
            )
        }
    }

    val MIGRATION_18_19 = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN recordingStartBeforeMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_RECORDING_START_BEFORE_MINUTES}"
            )
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN recordingStopAfterMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_RECORDING_STOP_AFTER_MINUTES}"
            )
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN recordingStorageType TEXT NOT NULL DEFAULT '${RecordingStorageType.DEFAULT.storageValue}'"
            )
            db.execSQL("ALTER TABLE user_settings ADD COLUMN recordingInternalFolder TEXT")
            db.execSQL("ALTER TABLE user_settings ADD COLUMN recordingSmbHost TEXT")
            db.execSQL("ALTER TABLE user_settings ADD COLUMN recordingSmbShare TEXT")
            db.execSQL("ALTER TABLE user_settings ADD COLUMN recordingSmbUsername TEXT")
            db.execSQL("ALTER TABLE user_settings ADD COLUMN recordingSmbPassword TEXT")
            db.execSQL("ALTER TABLE user_settings ADD COLUMN recordingSmbPath TEXT")
        }
    }

    val MIGRATION_19_20 = object : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE user_settings ADD COLUMN recordingStorageTreeUri TEXT")
        }
    }

    val MIGRATION_20_21 = object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN recordingSmbConnected INTEGER NOT NULL DEFAULT 0"
            )
        }
    }

    val MIGRATION_21_22 = object : Migration(21, 22) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS scheduled_recordings (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    name TEXT NOT NULL,
                    channelId TEXT NOT NULL,
                    channelName TEXT NOT NULL,
                    streamUrl TEXT NOT NULL,
                    streamUrlAlternatives TEXT NOT NULL,
                    userAgent TEXT,
                    startAtEpochMs INTEGER NOT NULL,
                    durationMinutes INTEGER NOT NULL,
                    repeatDaysMask INTEGER NOT NULL DEFAULT 0,
                    enabled INTEGER NOT NULL DEFAULT 1,
                    status TEXT NOT NULL DEFAULT 'SCHEDULED',
                    outputPath TEXT,
                    createdAtEpochMs INTEGER NOT NULL,
                    programStartTime INTEGER,
                    programEndTime INTEGER
                )
                """.trimIndent()
            )
        }
    }

    val MIGRATION_22_23 = object : Migration(22, 23) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE scheduled_recordings ADD COLUMN programDescription TEXT")
            db.execSQL("ALTER TABLE scheduled_recordings ADD COLUMN programCategory TEXT")
            db.execSQL("ALTER TABLE scheduled_recordings ADD COLUMN channelLogoUrl TEXT")
        }
    }

    val MIGRATION_23_24 = object : Migration(23, 24) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE scheduled_recordings ADD COLUMN outputUri TEXT")
        }
    }

    val MIGRATION_24_25 = object : Migration(24, 25) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE scheduled_recordings ADD COLUMN recordedDurationMinutes INTEGER")
        }
    }

    val MIGRATION_25_26 = object : Migration(25, 26) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE scheduled_recordings ADD COLUMN recordingStartedAtEpochMs INTEGER")
        }
    }

    val MIGRATION_26_27 = object : Migration(26, 27) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                ALTER TABLE user_settings
                ADD COLUMN audioDecoderMode TEXT NOT NULL DEFAULT 'software'
                """.trimIndent()
            )
        }
    }

    val MIGRATION_27_28 = object : Migration(27, 28) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN parentalControlEnabled INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL("ALTER TABLE user_settings ADD COLUMN parentalPin TEXT")
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN parentalProtectChannels INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN parentalProtectOptions INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN parentalBlockedChannelsJson TEXT NOT NULL DEFAULT ''"
            )
        }
    }

    val MIGRATION_28_29 = object : Migration(28, 29) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS user_settings_new (
                    id INTEGER NOT NULL PRIMARY KEY,
                    languageCode TEXT NOT NULL,
                    countryCode TEXT NOT NULL,
                    lastChannelOnStart INTEGER NOT NULL,
                    confirmExitOnBack INTEGER NOT NULL,
                    userAgent TEXT,
                    udpProxy TEXT,
                    videoDecoderMode TEXT NOT NULL,
                    playbackBufferMode TEXT NOT NULL DEFAULT 'instant',
                    defaultAspectRatio TEXT NOT NULL DEFAULT 'original',
                    liveReconnectMode TEXT NOT NULL DEFAULT 'normal',
                    networkTimeoutMode TEXT NOT NULL DEFAULT 'normal',
                    resumeVodPlayback INTEGER NOT NULL DEFAULT 1,
                    liveFastZap INTEGER NOT NULL DEFAULT 1,
                    useGlobalUserAgentForVod INTEGER NOT NULL DEFAULT 0,
                    playerEngineType TEXT NOT NULL DEFAULT 'auto',
                    videoRenderEngine TEXT NOT NULL DEFAULT 'surface_view',
                    keepScreenOn INTEGER NOT NULL DEFAULT 1,
                    autoRetryChannels INTEGER NOT NULL DEFAULT 1,
                    externalPlayerMode TEXT NOT NULL DEFAULT 'no',
                    liveReconnectMaxAttempts INTEGER NOT NULL DEFAULT 3,
                    programReminderMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_PROGRAM_REMINDER_MINUTES},
                    eventReminderMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_EVENT_REMINDER_MINUTES},
                    recordingStartBeforeMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_RECORDING_START_BEFORE_MINUTES},
                    recordingStopAfterMinutes INTEGER NOT NULL DEFAULT ${AppConfig.DEFAULT_RECORDING_STOP_AFTER_MINUTES},
                    recordingStorageType TEXT NOT NULL DEFAULT '${RecordingStorageType.DEFAULT.storageValue}',
                    recordingInternalFolder TEXT,
                    recordingSmbHost TEXT,
                    recordingSmbShare TEXT,
                    recordingSmbUsername TEXT,
                    recordingSmbPassword TEXT,
                    recordingSmbPath TEXT,
                    recordingStorageTreeUri TEXT,
                    recordingSmbConnected INTEGER NOT NULL DEFAULT 0,
                    audioDecoderMode TEXT NOT NULL DEFAULT 'software',
                    parentalControlEnabled INTEGER NOT NULL DEFAULT 0,
                    parentalPin TEXT,
                    parentalProtectChannels INTEGER NOT NULL DEFAULT 0,
                    parentalProtectOptions INTEGER NOT NULL DEFAULT 0,
                    parentalBlockedChannelsJson TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO user_settings_new (
                    id, languageCode, countryCode, lastChannelOnStart, confirmExitOnBack,
                    userAgent, udpProxy, videoDecoderMode, playbackBufferMode,
                    defaultAspectRatio, liveReconnectMode, networkTimeoutMode,
                    resumeVodPlayback, liveFastZap, useGlobalUserAgentForVod,
                    playerEngineType, videoRenderEngine, keepScreenOn, autoRetryChannels,
                    externalPlayerMode, liveReconnectMaxAttempts, programReminderMinutes,
                    eventReminderMinutes, recordingStartBeforeMinutes,
                    recordingStopAfterMinutes, recordingStorageType, recordingInternalFolder,
                    recordingSmbHost, recordingSmbShare, recordingSmbUsername,
                    recordingSmbPassword, recordingSmbPath, recordingStorageTreeUri,
                    recordingSmbConnected, audioDecoderMode, parentalControlEnabled,
                    parentalPin, parentalProtectChannels, parentalProtectOptions,
                    parentalBlockedChannelsJson
                )
                SELECT
                    id, languageCode, countryCode, lastChannelOnStart, confirmExitOnBack,
                    userAgent, udpProxy, videoDecoderMode, playbackBufferMode,
                    defaultAspectRatio, liveReconnectMode, networkTimeoutMode,
                    resumeVodPlayback, liveFastZap, useGlobalUserAgentForVod,
                    playerEngineType, videoRenderEngine, keepScreenOn, autoRetryChannels,
                    externalPlayerMode, liveReconnectMaxAttempts, programReminderMinutes,
                    eventReminderMinutes, recordingStartBeforeMinutes,
                    recordingStopAfterMinutes, recordingStorageType, recordingInternalFolder,
                    recordingSmbHost, recordingSmbShare, recordingSmbUsername,
                    recordingSmbPassword, recordingSmbPath, recordingStorageTreeUri,
                    recordingSmbConnected, audioDecoderMode, parentalControlEnabled,
                    parentalPin, parentalProtectChannels, parentalProtectOptions,
                    parentalBlockedChannelsJson
                FROM user_settings
                """.trimIndent()
            )
            db.execSQL("DROP TABLE user_settings")
            db.execSQL("ALTER TABLE user_settings_new RENAME TO user_settings")
        }
    }

    val MIGRATION_29_30 = object : Migration(29, 30) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // El ajuste de aspecto por defecto nunca se pudo cambiar desde la UI hasta ahora (el
            // selector del reproductor no lo guardaba, ver PlaybackAspectPreference), así que
            // cualquier fila con 'original' es forzosamente el valor de fábrica sin tocar, nunca
            // una elección real del usuario -- migrar a '16_9' (el nuevo por defecto) es seguro.
            db.execSQL(
                """
                UPDATE user_settings
                SET defaultAspectRatio = '16_9'
                WHERE defaultAspectRatio = 'original'
                """.trimIndent()
            )
        }
    }

    val MIGRATION_30_31 = object : Migration(30, 31) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Control parental: "Volver a pedir el PIN cuando" (ParentalPinRepeatMode).
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN parentalPinRepeatMode TEXT NOT NULL DEFAULT 'on_unprotected_channel'"
            )
        }
    }

    val MIGRATION_31_32 = object : Migration(31, 32) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // "Desactivar editor de opciones del canal" (Reproducción): doble click en TV /
            // mantener pulsado en móvil sobre un canal/programa. Habilitado por defecto (0 = no
            // desactivado).
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN disableChannelOptionsEditor INTEGER NOT NULL DEFAULT 0"
            )
        }
    }

    val MIGRATION_32_33 = object : Migration(32, 33) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // "Aviso de siguiente capítulo" (Reproducción): segundos de antelación; 0 = desactivado.
            // 60 = valor por defecto (AppConfig.DEFAULT_NEXT_EPISODE_PROMPT_SECONDS).
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN nextEpisodePromptSeconds INTEGER NOT NULL DEFAULT 60"
            )
        }
    }

    val MIGRATION_37_38 = object : Migration(37, 38) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Título del evento en el idioma de la app (el español sigue siendo el de las reglas).
            db.execSQL("ALTER TABLE sports_events ADD COLUMN eventoLocal TEXT NOT NULL DEFAULT ''")
        }
    }

    val MIGRATION_36_37 = object : Migration(36, 37) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Deportes pasa a la API de Play Arena. Eventos, equipos y ligas son caché de la API
            // antigua (otros identificadores y nombres): se vacían y se vuelven a descargar. La
            // configuración del usuario se conserva.
            db.execSQL("ALTER TABLE sports_events ADD COLUMN genero TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE sports_cache_meta ADD COLUMN eventsHash TEXT NOT NULL DEFAULT ''")
            db.execSQL("DELETE FROM sports_events")
            db.execSQL("DELETE FROM sports_teams")
            db.execSQL("DELETE FROM sports_leagues")
            db.execSQL("UPDATE sports_cache_meta SET eventsFetchedAt = 0, teamsFetchedAt = 0, eventsEnabled = 1")
        }
    }

    val MIGRATION_35_36 = object : Migration(35, 36) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Gestor de archivos unificado: lista de servidores SMB con nombre. El servidor único de
            // los ajustes (si lo hay) pasa a ser el primero; las columnas antiguas no se tocan.
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `smb_servers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `host` TEXT NOT NULL, `share` TEXT NOT NULL, " +
                    "`username` TEXT, `password` TEXT)"
            )
            db.execSQL(
                "INSERT INTO smb_servers(name, host, share, username, password) " +
                    "SELECT 'SMB', TRIM(recordingSmbHost), COALESCE(TRIM(recordingSmbShare), ''), " +
                    "recordingSmbUsername, recordingSmbPassword FROM user_settings " +
                    "WHERE recordingSmbHost IS NOT NULL AND TRIM(recordingSmbHost) <> '' LIMIT 1"
            )
        }
    }

    val MIGRATION_34_35 = object : Migration(34, 35) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // "Acción al pulsar OK dos veces" en la guía de TV. Quien ya tenía el editor de opciones
            // del canal desactivado conserva ese comportamiento ("none"); el resto, menú de grabación.
            db.execSQL(
                "ALTER TABLE user_settings ADD COLUMN guideDoubleClickAction TEXT NOT NULL DEFAULT 'recording'"
            )
            db.execSQL(
                "UPDATE user_settings SET guideDoubleClickAction = 'none' WHERE disableChannelOptionsEditor = 1"
            )
        }
    }

    val MIGRATION_33_34 = object : Migration(33, 34) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Aspecto propio del VOD (antes compartía defaultAspectRatio con los canales, 16:9).
            // Va en su propia versión: hubo instalaciones de desarrollo ya en la 33 sin esta columna
            // (Room se negaba a abrir la base de datos). Por lo mismo se comprueba antes de añadirla.
            var hasColumn = false
            db.query("PRAGMA table_info(user_settings)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex) == "vodAspectRatio") hasColumn = true
                }
            }
            if (!hasColumn) {
                db.execSQL(
                    "ALTER TABLE user_settings ADD COLUMN vodAspectRatio TEXT NOT NULL DEFAULT 'original'"
                )
            }
            // Esas mismas instalaciones de desarrollo crearon el aviso de siguiente capítulo con el
            // valor provisional 150; el definitivo es 60. Quien llega desde la 32 ya tiene 60.
            db.execSQL("UPDATE user_settings SET nextEpisodePromptSeconds = 60 WHERE nextEpisodePromptSeconds = 150")
        }
    }
}
