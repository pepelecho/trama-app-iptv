package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.trama.trama.data.local.entities.WatchHistoryEntryEntity

@Dao
interface WatchHistoryDao {

    @Query("SELECT * FROM watch_history_entries ORDER BY watchedAt DESC")
    suspend fun getAll(): List<WatchHistoryEntryEntity>

    @Query("SELECT * FROM watch_history_entries ORDER BY watchedAt DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<WatchHistoryEntryEntity>

    @Query("SELECT * FROM watch_history_entries WHERE itemKey = :itemKey LIMIT 1")
    suspend fun getByKey(itemKey: String): WatchHistoryEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchHistoryEntryEntity)

    @Query("DELETE FROM watch_history_entries WHERE itemKey = :itemKey")
    suspend fun deleteByKey(itemKey: String)

    @Query("DELETE FROM watch_history_entries WHERE itemKey IN (:itemKeys)")
    suspend fun deleteByKeys(itemKeys: List<String>)

    @Query("DELETE FROM watch_history_entries")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<WatchHistoryEntryEntity>)

    @Transaction
    suspend fun replaceAll(entries: List<WatchHistoryEntryEntity>) {
        deleteAll()
        if (entries.isNotEmpty()) insertAll(entries)
    }
}
