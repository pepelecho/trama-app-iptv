package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.trama.trama.data.local.entities.SportsCacheMetaEntity
import com.trama.trama.data.local.entities.SportsEventEntity
import com.trama.trama.data.local.entities.SportsFilterSportEntity
import com.trama.trama.data.local.entities.SportsFeaturedRuleEntity
import com.trama.trama.data.local.entities.SportsLeagueEntity
import com.trama.trama.data.local.entities.SportsSportPriorityEntity
import com.trama.trama.data.local.entities.SportsTeamEntity

@Dao
interface SportsEventDao {
    @Query("SELECT * FROM sports_events ORDER BY fechaInicio ASC")
    suspend fun getAll(): List<SportsEventEntity>

    @Query("DELETE FROM sports_events")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(events: List<SportsEventEntity>)

    @Transaction
    suspend fun replaceAll(events: List<SportsEventEntity>) {
        deleteAll()
        if (events.isNotEmpty()) insertAll(events)
    }
}

@Dao
interface SportsTeamDao {
    @Query("SELECT * FROM sports_teams ORDER BY nombre ASC")
    suspend fun getAll(): List<SportsTeamEntity>

    @Query("DELETE FROM sports_teams")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(teams: List<SportsTeamEntity>)
}

@Dao
interface SportsLeagueDao {
    @Query("SELECT * FROM sports_leagues ORDER BY nombre ASC")
    suspend fun getAll(): List<SportsLeagueEntity>

    @Query("DELETE FROM sports_leagues")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(leagues: List<SportsLeagueEntity>)
}

@Dao
interface SportsConfigDao {
    @Query("SELECT * FROM sports_sport_priorities ORDER BY sortOrder ASC")
    suspend fun getSportPriorities(): List<SportsSportPriorityEntity>

    @Query("DELETE FROM sports_sport_priorities")
    suspend fun deleteSportPriorities()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSportPriorities(items: List<SportsSportPriorityEntity>)

    @Query("SELECT * FROM sports_filter_sports ORDER BY sortOrder ASC")
    suspend fun getFilterSports(): List<SportsFilterSportEntity>

    @Query("DELETE FROM sports_filter_sports")
    suspend fun deleteFilterSports()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFilterSports(items: List<SportsFilterSportEntity>)

    @Query("SELECT * FROM sports_featured_rules ORDER BY sortOrder ASC")
    suspend fun getFeaturedRules(): List<SportsFeaturedRuleEntity>

    @Query("DELETE FROM sports_featured_rules")
    suspend fun deleteFeaturedRules()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFeaturedRules(items: List<SportsFeaturedRuleEntity>)

    @Query("SELECT * FROM sports_cache_meta WHERE id = 1 LIMIT 1")
    suspend fun getCacheMeta(): SportsCacheMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCacheMeta(meta: SportsCacheMetaEntity)

    @Transaction
    suspend fun replaceSportPriorities(items: List<SportsSportPriorityEntity>) {
        deleteSportPriorities()
        if (items.isNotEmpty()) insertSportPriorities(items)
    }

    @Transaction
    suspend fun replaceFilterSports(items: List<SportsFilterSportEntity>) {
        deleteFilterSports()
        if (items.isNotEmpty()) insertFilterSports(items)
    }

    @Transaction
    suspend fun replaceFeaturedRules(items: List<SportsFeaturedRuleEntity>) {
        deleteFeaturedRules()
        if (items.isNotEmpty()) insertFeaturedRules(items)
    }

    @Transaction
    suspend fun replaceAllConfig(
        priorities: List<SportsSportPriorityEntity>,
        filters: List<SportsFilterSportEntity>,
        featuredRules: List<SportsFeaturedRuleEntity>,
        cacheMeta: SportsCacheMetaEntity
    ) {
        replaceSportPriorities(priorities)
        replaceFilterSports(filters)
        replaceFeaturedRules(featuredRules)
        upsertCacheMeta(cacheMeta)
    }
}
