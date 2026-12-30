package com.trama.trama.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.trama.trama.core.constants.DatabaseConstants
import com.trama.trama.data.local.converters.UserSettingsConverters
import com.trama.trama.data.local.dao.MyListDao
import com.trama.trama.data.local.dao.RecordingDao
import com.trama.trama.data.local.dao.SmbServerDao
import com.trama.trama.data.local.dao.UserSettingsDao
import com.trama.trama.data.local.dao.WatchHistoryDao
import com.trama.trama.data.local.dao.SportsConfigDao
import com.trama.trama.data.local.dao.SportsEventDao
import com.trama.trama.data.local.dao.SportsLeagueDao
import com.trama.trama.data.local.dao.SportsTeamDao
import com.trama.trama.data.local.entities.MyListEntryEntity
import com.trama.trama.data.local.entities.SportsCacheMetaEntity
import com.trama.trama.data.local.entities.SportsEventEntity
import com.trama.trama.data.local.entities.SportsFilterSportEntity
import com.trama.trama.data.local.entities.SportsFeaturedRuleEntity
import com.trama.trama.data.local.entities.SportsLeagueEntity
import com.trama.trama.data.local.entities.SportsSportPriorityEntity
import com.trama.trama.data.local.entities.SportsTeamEntity
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.entities.SmbServerEntity
import com.trama.trama.data.local.entities.UserSettingsEntity
import com.trama.trama.data.local.entities.WatchHistoryEntryEntity

@Database(
    entities = [
        UserSettingsEntity::class,
        MyListEntryEntity::class,
        WatchHistoryEntryEntity::class,
        SportsEventEntity::class,
        SportsLeagueEntity::class,
        SportsTeamEntity::class,
        SportsSportPriorityEntity::class,
        SportsFilterSportEntity::class,
        SportsFeaturedRuleEntity::class,
        SportsCacheMetaEntity::class,
        ScheduledRecordingEntity::class,
        SmbServerEntity::class
    ],
    version = 38,
    exportSchema = false
)
@TypeConverters(UserSettingsConverters::class)
abstract class UserSettingsDatabase : RoomDatabase() {

    abstract fun userSettingsDao(): UserSettingsDao

    abstract fun myListDao(): MyListDao

    abstract fun watchHistoryDao(): WatchHistoryDao

    abstract fun sportsEventDao(): SportsEventDao

    abstract fun sportsTeamDao(): SportsTeamDao

    abstract fun sportsLeagueDao(): SportsLeagueDao

    abstract fun sportsConfigDao(): SportsConfigDao

    abstract fun recordingDao(): RecordingDao

    abstract fun smbServerDao(): SmbServerDao

    companion object {

        @Volatile
        private var INSTANCE: UserSettingsDatabase? = null

        fun getInstance(context: Context): UserSettingsDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    UserSettingsDatabase::class.java,
                    DatabaseConstants.USER_SETTINGS_DATABASE_NAME
                )
                    .addMigrations(
                        UserSettingsMigrations.MIGRATION_1_2,
                        UserSettingsMigrations.MIGRATION_2_3,
                        UserSettingsMigrations.MIGRATION_3_4,
                        UserSettingsMigrations.MIGRATION_4_5,
                        UserSettingsMigrations.MIGRATION_5_6,
                        UserSettingsMigrations.MIGRATION_6_7,
                        UserSettingsMigrations.MIGRATION_7_8,
                        UserSettingsMigrations.MIGRATION_8_9,
                        UserSettingsMigrations.MIGRATION_9_10,
                        UserSettingsMigrations.MIGRATION_10_11,
                        UserSettingsMigrations.MIGRATION_11_12,
                        UserSettingsMigrations.MIGRATION_12_13,
                        UserSettingsMigrations.MIGRATION_13_14,
                        UserSettingsMigrations.MIGRATION_14_15,
                        UserSettingsMigrations.MIGRATION_15_16,
                        UserSettingsMigrations.MIGRATION_16_17,
                        UserSettingsMigrations.MIGRATION_17_18,
                        UserSettingsMigrations.MIGRATION_18_19,
                        UserSettingsMigrations.MIGRATION_19_20,
                        UserSettingsMigrations.MIGRATION_20_21,
                        UserSettingsMigrations.MIGRATION_21_22,
                        UserSettingsMigrations.MIGRATION_22_23,
                        UserSettingsMigrations.MIGRATION_23_24,
                        UserSettingsMigrations.MIGRATION_24_25,
                        UserSettingsMigrations.MIGRATION_25_26,
                        UserSettingsMigrations.MIGRATION_26_27,
                        UserSettingsMigrations.MIGRATION_27_28,
                        UserSettingsMigrations.MIGRATION_28_29,
                        UserSettingsMigrations.MIGRATION_29_30,
                        UserSettingsMigrations.MIGRATION_30_31,
                        UserSettingsMigrations.MIGRATION_31_32,
                        UserSettingsMigrations.MIGRATION_32_33,
                        UserSettingsMigrations.MIGRATION_33_34,
                        UserSettingsMigrations.MIGRATION_34_35,
                        UserSettingsMigrations.MIGRATION_35_36,
                        UserSettingsMigrations.MIGRATION_36_37,
                        UserSettingsMigrations.MIGRATION_37_38
                    )
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
