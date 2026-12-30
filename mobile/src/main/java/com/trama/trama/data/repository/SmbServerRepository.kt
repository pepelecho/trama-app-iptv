package com.trama.trama.data.repository

import com.trama.trama.data.local.dao.SmbServerDao
import com.trama.trama.data.local.entities.SmbServerEntity
import com.trama.trama.recording.RecordingSmbConfig
import kotlinx.coroutines.flow.Flow

/** Servidores SMB guardados por el usuario (gestor de archivos unificado). */
class SmbServerRepository(private val dao: SmbServerDao) {

    fun observeAll(): Flow<List<SmbServerEntity>> = dao.observeAll()

    suspend fun all(): List<SmbServerEntity> = dao.getAll()

    suspend fun get(id: Long): SmbServerEntity? = dao.getById(id)

    /**
     * Guarda (id 0) o actualiza (id existente) un servidor, recortando los textos. Falla si falta
     * nombre o dirección (el recurso compartido es opcional). Devuelve el id del servidor.
     */
    suspend fun save(server: SmbServerEntity): Result<Long> {
        val clean = server.copy(
            name = server.name.trim(),
            host = server.host.trim(),
            share = server.share.trim(),
            username = server.username?.trim()?.takeIf { it.isNotEmpty() },
            password = server.password?.takeIf { it.isNotEmpty() }
        )
        if (clean.name.isEmpty() || clean.host.isEmpty()) {
            return Result.failure(IllegalArgumentException("Faltan nombre o dirección"))
        }
        return runCatching { dao.upsert(clean).let { if (clean.id != 0L) clean.id else it } }
    }

    suspend fun delete(id: Long) = dao.delete(id)
}

/** Configuración SMB que entienden el cliente y la grabación (misma forma que la de los ajustes). */
fun SmbServerEntity.toRecordingConfig(): RecordingSmbConfig = RecordingSmbConfig(
    host = host,
    share = share,
    username = username,
    password = password
)
