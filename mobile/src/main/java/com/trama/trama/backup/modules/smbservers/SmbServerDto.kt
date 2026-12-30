package com.trama.trama.backup.modules.smbservers

import com.trama.trama.data.local.entities.SmbServerEntity

/** Espejo de [SmbServerEntity]; `id` se omite (se regenera al restaurar, nada lo referencia). */
data class SmbServerDto(
    val name: String,
    val host: String,
    val share: String,
    val username: String?,
    val password: String?
)

fun SmbServerEntity.toDto(): SmbServerDto = SmbServerDto(name, host, share, username, password)

fun SmbServerDto.toEntity(): SmbServerEntity = SmbServerEntity(
    name = name,
    host = host,
    share = share,
    username = username,
    password = password
)
