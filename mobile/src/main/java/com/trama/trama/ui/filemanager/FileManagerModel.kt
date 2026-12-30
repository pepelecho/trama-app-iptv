package com.trama.trama.ui.filemanager

import com.trama.trama.data.local.entities.SmbServerEntity
import java.util.Locale

/** Volumen local montado (interno, USB, SD) tal como lo enseña el gestor. */
data class LocalVolume(val name: String, val path: String, val detail: String = "")

/** Fila de la pantalla de ubicaciones. */
sealed interface LocationItem {
    data class Local(val volume: LocalVolume) : LocationItem
    data class Server(val server: SmbServerEntity) : LocationItem
    data object AddServer : LocationItem
}

/** Lo que devuelve el gestor al elegir: una ruta local o un servidor con una ruta relativa a su recurso. */
sealed interface FileManagerResult {
    data class Local(val path: String) : FileManagerResult
    data class Smb(val server: SmbServerEntity, val relativePath: String) : FileManagerResult
}

/** Lógica pura del gestor de archivos (sin vistas), para poder probarla. */
object FileManagerModel {

    /** Local primero (si procede), después los servidores guardados y, al final, «Añadir servidor». */
    fun locations(
        localVolumes: List<LocalVolume>,
        servers: List<SmbServerEntity>,
        includeLocal: Boolean
    ): List<LocationItem> = buildList {
        if (includeLocal) localVolumes.forEach { add(LocationItem.Local(it)) }
        servers.forEach { add(LocationItem.Server(it)) }
        add(LocationItem.AddServer)
    }

    /** Servidor, recurso compartido y cada carpeta de [relativePath] (separada por `\` o `/`). */
    fun smbBreadcrumb(server: SmbServerEntity, relativePath: String): List<String> =
        listOfNotNull(server.name, server.share.ifBlank { null }) + relativePath.split('\\', '/').filter { it.isNotBlank() }

    /**
     * Servidor sin recurso fijo: la primera carpeta de [path] es el recurso compartido. Devuelve el
     * servidor con ese recurso ya puesto y la ruta que queda dentro de él. Con recurso fijo, no cambia nada.
     */
    fun resolveShare(server: SmbServerEntity, path: String): Pair<SmbServerEntity, String> {
        if (server.share.isNotBlank()) return server to path
        val parts = path.split('\\', '/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return server to ""
        return server.copy(share = parts.first()) to parts.drop(1).joinToString("/")
    }

    /** Nombre del volumen y cada carpeta de [path] por debajo de [volumePath]. */
    fun localBreadcrumb(volumeName: String, volumePath: String, path: String): List<String> {
        val base = volumePath.trimEnd('/')
        val rest = if (path.startsWith(base)) path.removePrefix(base) else ""
        return listOf(volumeName) + rest.split('/').filter { it.isNotBlank() }
    }

    /** B, KB, MB o GB con coma decimal (un decimal solo desde MB). */
    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "${kb.toLong()} KB"
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb).replace('.', ',')
        return String.format(Locale.US, "%.1f GB", mb / 1024.0).replace('.', ',')
    }
}
