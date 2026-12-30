package com.trama.trama.recording

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.EnumSet

class RecordingSmbClient {

    data class OpenedOutputFile(
        val displayPath: String,
        val outputStream: OutputStream,
        private val closer: () -> Unit
    ) {
        fun close() = closer()
    }

    private class SmbWriteHandle(
        private val client: SMBClient,
        private val connection: Connection,
        private val session: Session,
        private val share: DiskShare,
        private val file: com.hierynomus.smbj.share.File
    ) {
        fun outputStream(): OutputStream = file.outputStream

        fun close() {
            runCatching { file.close() }
            runCatching { share.close() }
            runCatching { session.close() }
            runCatching { connection.close() }
            runCatching { client.close() }
        }
    }

    suspend fun openOutputFile(
        config: RecordingSmbConfig,
        relativeFolder: String,
        fileName: String
    ): Result<OpenedOutputFile> = withContext(Dispatchers.IO) {
        runCatching {
            val client = SMBClient()
            val connection = client.connect(config.host)
            val auth = AuthenticationContext(
                config.username.orEmpty(),
                config.password?.toCharArray() ?: CharArray(0),
                ""
            )
            val session = connection.authenticate(auth)
            val share = session.connectShare(config.share) as DiskShare
            val smbPath = buildSmbFilePath(relativeFolder, fileName)
            val file = share.openFile(
                smbPath,
                EnumSet.of(AccessMask.GENERIC_WRITE),
                null,
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                null
            )
            val handle = SmbWriteHandle(client, connection, session, share, file)
            OpenedOutputFile(
                displayPath = "\\\\${config.host}\\${config.share}\\${smbPath.trimStart('\\')}",
                outputStream = handle.outputStream(),
                closer = { handle.close() }
            )
        }
    }

    suspend fun deleteFileAtRelativePath(
        config: RecordingSmbConfig,
        relativePath: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val smbPath = relativePath.trim().replace('/', '\\').trimStart('\\')
        if (smbPath.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Ruta SMB vacía"))
        }
        runWithShare(config) { share ->
            share.rm(smbPath)
        }
    }

    suspend fun fileSizeAtRelativePath(
        config: RecordingSmbConfig,
        relativePath: String
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val smbPath = normalizeSmbRelativePath(relativePath)
            runWithShare(config) { share ->
                share.getFileInformation(smbPath).standardInformation.endOfFile
            }.getOrThrow()
        }
    }

    suspend fun copyFileAtRelativePathTo(
        config: RecordingSmbConfig,
        relativePath: String,
        destination: java.io.File
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val opened = openSmbFileForRead(config, relativePath)
            try {
                destination.parentFile?.mkdirs()
                destination.outputStream().use { output ->
                    opened.file.read(output)
                }
            } finally {
                opened.close()
            }
        }
    }

    private data class OpenedSmbReadFile(
        private val client: SMBClient,
        private val connection: Connection,
        private val session: Session,
        private val share: DiskShare,
        val file: com.hierynomus.smbj.share.File
    ) {

        fun close() {
            runCatching { file.close() }
            runCatching { share.close() }
            runCatching { session.close() }
            runCatching { connection.close() }
            runCatching { client.close() }
        }
    }

    private fun openSmbFileForRead(
        config: RecordingSmbConfig,
        relativePath: String
    ): OpenedSmbReadFile {
        val client = SMBClient()
        val connection = client.connect(config.host)
        val auth = AuthenticationContext(
            config.username.orEmpty(),
            config.password?.toCharArray() ?: CharArray(0),
            ""
        )
        val session = connection.authenticate(auth)
        val share = session.connectShare(config.share) as DiskShare
        val smbPath = normalizeSmbRelativePath(relativePath)
        val file = share.openFile(
            smbPath,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            null
        )
        return OpenedSmbReadFile(client, connection, session, share, file)
    }

    private fun normalizeSmbRelativePath(relativePath: String): String =
        relativePath.trim().replace('/', '\\').trimStart('\\')

    /**
     * Recursos compartidos del servidor (sin los administrativos terminados en `$`), para poder
     * dejar vacío el recurso al guardar un servidor y elegirlo navegando.
     */
    suspend fun listShares(config: RecordingSmbConfig): Result<List<String>> = withContext(Dispatchers.IO) {
        val client = SMBClient()
        var connection: Connection? = null
        var session: Session? = null
        try {
            connection = client.connect(config.host)
            val auth = AuthenticationContext(
                config.username.orEmpty(),
                config.password?.toCharArray() ?: CharArray(0),
                ""
            )
            session = connection.authenticate(auth)
            val transport = SMBTransportFactories.SRVSVC.getTransport(session)
            val names = ServerService(transport).shares0
                .map { it.netName }
                .filter { it.isNotBlank() && !it.endsWith("$") }
                .sortedBy { it.lowercase() }
            Result.success(names)
        } catch (error: Exception) {
            Result.failure(error)
        } finally {
            runCatching { session?.close() }
            runCatching { connection?.close() }
            runCatching { client.close() }
        }
    }

    suspend fun testConnection(config: RecordingSmbConfig): Result<Unit> = withContext(Dispatchers.IO) {
        runWithShare(config) { share ->
            listDirectory(share, "")
        }.map { }
    }

    suspend fun listFolders(
        config: RecordingSmbConfig,
        relativePath: String
    ): Result<List<SmbFolderEntry>> = withContext(Dispatchers.IO) {
        runWithShare(config) { share ->
            val normalizedPath = normalizePath(relativePath)
            listDirectory(share, normalizedPath)
                .asSequence()
                .filter { info -> isDirectory(info) }
                .map { info ->
                    SmbFolderEntry(
                        name = info.fileName,
                        path = joinPath(normalizedPath, info.fileName)
                    )
                }
                .sortedBy { it.name.lowercase() }
                .toList()
        }
    }

    /** Como [listFolders] pero incluye también archivos, para un selector que permita elegir uno. */
    suspend fun listEntries(
        config: RecordingSmbConfig,
        relativePath: String
    ): Result<List<SmbBrowseEntry>> = withContext(Dispatchers.IO) {
        runWithShare(config) { share ->
            val normalizedPath = normalizePath(relativePath)
            listDirectory(share, normalizedPath)
                .asSequence()
                .filter { info -> info.fileName != "." && info.fileName != ".." }
                .map { info ->
                    SmbBrowseEntry(
                        name = info.fileName,
                        path = joinPath(normalizedPath, info.fileName),
                        isDirectory = isDirectory(info),
                        size = if (isDirectory(info)) -1 else info.endOfFile,
                        modifiedAt = runCatching { info.lastWriteTime.toEpochMillis() }.getOrDefault(-1)
                    )
                }
                .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                .toList()
        }
    }

    private fun listDirectory(
        share: DiskShare,
        relativePath: String
    ): List<FileIdBothDirectoryInformation> {
        val path = smbListPath(relativePath)
        return try {
            share.list(path)
        } catch (_: Exception) {
            if (path == ROOT_LIST_PATH) {
                share.list("")
            } else {
                throw IllegalStateException("No se pudo listar la carpeta SMB")
            }
        }
    }

    private inline fun <T> runWithShare(
        config: RecordingSmbConfig,
        block: (DiskShare) -> T
    ): Result<T> {
        val client = SMBClient()
        var connection: Connection? = null
        var session: Session? = null
        var share: DiskShare? = null
        return try {
            connection = client.connect(config.host)
            val auth = AuthenticationContext(
                config.username.orEmpty(),
                config.password?.toCharArray() ?: CharArray(0),
                ""
            )
            session = connection.authenticate(auth)
            share = session.connectShare(config.share) as DiskShare
            Result.success(block(share))
        } catch (error: Exception) {
            Result.failure(error)
        } finally {
            runCatching { share?.close() }
            runCatching { session?.close() }
            runCatching { connection?.close() }
            runCatching { client.close() }
        }
    }

    private fun isDirectory(info: FileIdBothDirectoryInformation): Boolean {
        if (info.fileName == "." || info.fileName == "..") return false
        return (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
    }

    companion object {
        private const val ROOT_LIST_PATH = "\\"

        fun normalizePath(path: String): String =
            path.trim().trim('/').trim('\\').replace('\\', '/')

        fun smbListPath(relativePath: String): String {
            val normalized = normalizePath(relativePath)
            return if (normalized.isBlank()) ROOT_LIST_PATH else normalized.replace('/', '\\')
        }

        fun joinPath(parent: String, child: String): String {
            val base = normalizePath(parent)
            val name = child.trim()
            return if (base.isBlank()) name else "$base/$name"
        }

        fun parentPath(path: String): String? {
            val normalized = normalizePath(path)
            if (normalized.isBlank()) return null
            val index = normalized.lastIndexOf('/')
            return if (index < 0) "" else normalized.substring(0, index)
        }

        fun buildSmbFilePath(relativeFolder: String, fileName: String): String {
            val folder = smbListPath(relativeFolder).trimEnd('\\')
            return if (folder.isBlank() || folder == ROOT_LIST_PATH.trimEnd('\\')) {
                fileName
            } else {
                "$folder\\$fileName"
            }
        }
    }
}
