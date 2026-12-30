package com.trama.trama.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.trama.trama.core.constants.DatabaseConstants
import com.trama.trama.data.local.converters.Converters
import com.trama.trama.data.local.dao.CategoryDao
import com.trama.trama.data.local.dao.ChannelDao
import com.trama.trama.data.local.dao.EpgAliasDao
import com.trama.trama.data.local.dao.EpgChannelDao
import com.trama.trama.data.local.dao.EpgChannelResolutionDao
import com.trama.trama.data.local.dao.EpgProgrammeDao
import com.trama.trama.data.local.dao.EpgProgrammeStagingDao
import com.trama.trama.data.local.dao.EpisodeDao
import com.trama.trama.data.local.dao.EpgSourceDao
import com.trama.trama.data.local.dao.MovieDao
import com.trama.trama.data.local.dao.PlaylistDao
import com.trama.trama.data.local.dao.SeriesDao
import com.trama.trama.data.local.dao.SeriesDetailDao
import com.trama.trama.data.local.dao.VodDetailDao
import com.trama.trama.data.local.entities.CategoryEntity
import com.trama.trama.data.local.entities.ChannelEntity
import com.trama.trama.data.local.entities.ChannelFtsEntity
import com.trama.trama.data.local.entities.EpgAliasEntity
import com.trama.trama.data.local.entities.EpgChannelEntity
import com.trama.trama.data.local.entities.EpgChannelResolutionEntity
import com.trama.trama.data.local.entities.EpgProgrammeEntity
import com.trama.trama.data.local.entities.EpgProgrammeStagingEntity
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.local.entities.EpisodeEntity
import com.trama.trama.data.local.entities.MovieEntity
import com.trama.trama.data.local.entities.MovieFtsEntity
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.entities.SeriesDetailEntity
import com.trama.trama.data.local.entities.SeriesEntity
import com.trama.trama.data.local.entities.SeriesFtsEntity
import com.trama.trama.data.local.entities.VodDetailEntity

@Database(
    entities = [
        PlaylistEntity::class,
        EpgSourceEntity::class,
        CategoryEntity::class,
        VodDetailEntity::class,
        SeriesDetailEntity::class,
        ChannelEntity::class,
        MovieEntity::class,
        SeriesEntity::class,
        EpisodeEntity::class,
        MovieFtsEntity::class,
        SeriesFtsEntity::class,
        ChannelFtsEntity::class,
        EpgChannelEntity::class,
        EpgAliasEntity::class,
        EpgProgrammeEntity::class,
        EpgChannelResolutionEntity::class,
        EpgProgrammeStagingEntity::class
    ],
    version = 21,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class TramaDatabase : RoomDatabase() {

    abstract fun playlistDao(): PlaylistDao
    abstract fun epgSourceDao(): EpgSourceDao
    abstract fun categoryDao(): CategoryDao
    abstract fun vodDetailDao(): VodDetailDao
    abstract fun seriesDetailDao(): SeriesDetailDao
    abstract fun channelDao(): ChannelDao
    abstract fun movieDao(): MovieDao
    abstract fun seriesDao(): SeriesDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun epgChannelDao(): EpgChannelDao
    abstract fun epgAliasDao(): EpgAliasDao
    abstract fun epgProgrammeDao(): EpgProgrammeDao
    abstract fun epgChannelResolutionDao(): EpgChannelResolutionDao
    abstract fun epgProgrammeStagingDao(): EpgProgrammeStagingDao

    companion object {
        @Volatile
        private var INSTANCE: TramaDatabase? = null

        fun getDatabase(context: Context): TramaDatabase =
            INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    TramaDatabase::class.java,
                    DatabaseConstants.DATABASE_NAME
                )
                    .addMigrations(
                        TramaMigrations.MIGRATION_8_9,
                        TramaMigrations.MIGRATION_9_10,
                        TramaMigrations.MIGRATION_10_11,
                        TramaMigrations.MIGRATION_11_12,
                        TramaMigrations.MIGRATION_12_13,
                        TramaMigrations.MIGRATION_13_14,
                        TramaMigrations.MIGRATION_14_15,
                        TramaMigrations.MIGRATION_15_16,
                        TramaMigrations.MIGRATION_16_17,
                        TramaMigrations.MIGRATION_17_18,
                        TramaMigrations.MIGRATION_18_19,
                        TramaMigrations.MIGRATION_19_20,
                        TramaMigrations.MIGRATION_20_21
                    )
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
