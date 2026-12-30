package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.trama.trama.data.local.entities.MyListEntryEntity
import com.trama.trama.data.local.enums.MyListEntryType
import kotlinx.coroutines.flow.Flow

@Dao
interface MyListDao {

    @Query("SELECT * FROM my_list_entries WHERE entryType = :type ORDER BY addedAt DESC")
    fun observeByType(type: MyListEntryType): Flow<List<MyListEntryEntity>>

    @Query("SELECT * FROM my_list_entries ORDER BY addedAt DESC")
    suspend fun getAll(): List<MyListEntryEntity>

    @Query("SELECT * FROM my_list_entries WHERE entryType = :type ORDER BY addedAt DESC")
    suspend fun getByType(type: MyListEntryType): List<MyListEntryEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM my_list_entries WHERE itemKey = :itemKey LIMIT 1)")
    suspend fun exists(itemKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: MyListEntryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: MyListEntryEntity)

    @Query("SELECT * FROM my_list_entries WHERE itemKey = :itemKey LIMIT 1")
    suspend fun getByKey(itemKey: String): MyListEntryEntity?

    @Query(
        "SELECT * FROM my_list_entries WHERE itemKey LIKE 'REMINDER:SPORTS_AUTO:%' " +
            "OR itemKey LIKE 'SPORTS_AUTO:%'"
    )
    suspend fun getAutoSportsEntries(): List<MyListEntryEntity>

    @Query("DELETE FROM my_list_entries WHERE itemKey = :itemKey")
    suspend fun deleteByKey(itemKey: String)

    @Query("DELETE FROM my_list_entries WHERE itemKey IN (:itemKeys)")
    suspend fun deleteByKeys(itemKeys: List<String>)

    @Query("DELETE FROM my_list_entries")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<MyListEntryEntity>)

    @Transaction
    suspend fun replaceAll(entries: List<MyListEntryEntity>) {
        deleteAll()
        if (entries.isNotEmpty()) insertAll(entries)
    }
}
