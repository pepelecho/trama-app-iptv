package com.trama.trama.backup.pipeline

import com.trama.trama.backup.domain.BackupManifest
import com.trama.trama.backup.domain.ValidationError

sealed class BackupReadResult {

    /** [moduleData] contiene solo los módulos que este `BackupManager` reconoce y ha validado. */
    data class Success(
        val manifest: BackupManifest,
        val moduleData: Map<String, Any?>
    ) : BackupReadResult()

    /**
     * [code] es lo que la UI debe usar para elegir un mensaje localizado; [reason] es un detalle
     * técnico en inglés pensado para logs, no para mostrarse directamente al usuario.
     */
    data class Rejected(
        val code: BackupRejectionCode,
        val reason: String,
        val errors: List<ValidationError> = emptyList()
    ) : BackupReadResult()
}

enum class BackupRejectionCode {
    TOO_SMALL,
    INVALID_HEADER,
    UNSUPPORTED_KEY_VERSION,
    INTEGRITY_CHECK_FAILED,
    CORRUPT_CONTENT,
    MALFORMED_CONTENT,
    INVALID_MANIFEST,
    MODULE_VALIDATION_FAILED
}
