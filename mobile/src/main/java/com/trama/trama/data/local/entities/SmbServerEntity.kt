package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Servidor SMB guardado por el usuario (gestor de archivos unificado). Se identifica por un nombre
 * propio, para poder tener varios. [share] es el recurso compartido por el que se navega.
 */
@Entity(tableName = "smb_servers")
data class SmbServerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val host: String,
    val share: String,
    val username: String? = null,
    val password: String? = null
)
