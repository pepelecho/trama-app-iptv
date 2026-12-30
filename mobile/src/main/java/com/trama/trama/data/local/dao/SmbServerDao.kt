package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.trama.trama.data.local.entities.SmbServerEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SmbServerDao {

    @Query("SELECT * FROM smb_servers ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun observeAll(): Flow<List<SmbServerEntity>>

    @Query("SELECT * FROM smb_servers ORDER BY name COLLATE NOCASE ASC, id ASC")
    suspend fun getAll(): List<SmbServerEntity>

    @Query("SELECT * FROM smb_servers WHERE id = :id")
    suspend fun getById(id: Long): SmbServerEntity?

    /** Inserta (id 0) o reemplaza (id existente). Devuelve el id resultante. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SmbServerEntity): Long

    @Query("DELETE FROM smb_servers WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM smb_servers")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<SmbServerEntity>)

    @Transaction
    suspend fun replaceAll(entities: List<SmbServerEntity>) {
        deleteAll()
        insertAll(entities)
    }
}
