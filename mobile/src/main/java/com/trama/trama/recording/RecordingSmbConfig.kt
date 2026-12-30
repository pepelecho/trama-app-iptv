package com.trama.trama.recording

import com.trama.trama.data.local.model.AppConfig

data class RecordingSmbConfig(
    val host: String,
    val share: String,
    val username: String?,
    val password: String?
) {
    companion object {
        fun from(config: AppConfig): RecordingSmbConfig? {
            val hostInput = config.recordingSmbHost?.trim().orEmpty()
            val shareInput = config.recordingSmbShare?.trim().orEmpty()
            if (hostInput.isBlank() && shareInput.isBlank()) return null

            val credentials = credentialsFrom(config)

            parseUnc(hostInput, shareInput)?.let { parsed ->
                return parsed.copy(
                    username = credentials.first,
                    password = credentials.second
                )
            }

            val host = normalizeHost(hostInput)
            val share = normalizeShareName(shareInput)
            if (host.isBlank() || share.isBlank()) return null

            return RecordingSmbConfig(
                host = host,
                share = share,
                username = credentials.first,
                password = credentials.second
            )
        }

        fun forServer(config: AppConfig, host: String, share: String): RecordingSmbConfig? {
            val normalizedHost = host.trim()
            val normalizedShare = share.trim()
            if (normalizedHost.isBlank() || normalizedShare.isBlank()) return null
            val credentials = credentialsFrom(config)
            return RecordingSmbConfig(
                host = normalizedHost,
                share = normalizedShare,
                username = credentials.first,
                password = credentials.second
            )
        }

        private fun credentialsFrom(config: AppConfig): Pair<String?, String?> {
            val username = config.recordingSmbUsername?.trim()?.takeIf { it.isNotBlank() }
            val password = config.recordingSmbPassword?.trim()?.takeIf { it.isNotBlank() }
            return username to password
        }

        private fun parseUnc(hostInput: String, shareInput: String): RecordingSmbConfig? {
            val combined = when {
                hostInput.startsWith("\\\\") -> hostInput.trim('\\', '/')
                hostInput.startsWith("//") -> hostInput.removePrefix("//")
                shareInput.isBlank() && (hostInput.contains('\\') || hostInput.contains('/')) ->
                    hostInput.replace('/', '\\').trim('\\', '/')
                else -> return null
            }

            val segments = combined.split('\\', '/').filter { it.isNotBlank() }
            if (segments.size < 2) return null

            return RecordingSmbConfig(
                host = segments[0],
                share = segments[1],
                username = null,
                password = null
            )
        }

        private fun normalizeHost(raw: String): String {
            return raw.trim()
                .removePrefix("smb://")
                .removePrefix("//")
                .substringBefore('/')
                .substringBefore('\\')
                .trim()
        }

        private fun normalizeShareName(raw: String): String {
            return raw.trim()
                .trim('\\', '/')
                .substringBefore('/')
                .substringBefore('\\')
                .trim()
        }
    }
}

data class SmbFolderEntry(
    val name: String,
    val path: String
)

data class SmbBrowseEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    /** Tamaño en bytes (solo archivos) y última modificación en ms; -1 si no se conoce. */
    val size: Long = -1,
    val modifiedAt: Long = -1
)
