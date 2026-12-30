package com.trama.trama.core.net.splitvpn

import java.io.File
import java.io.FileOutputStream

/**
 * Cola en disco de líneas JSONL pendientes de subir al recurso compartido. Sobrevive a cierres del
 * proceso y a recursos SMB caídos.
 *
 * Dos ficheros: `pending.jsonl` (se va añadiendo) y `sending.jsonl` (lote en vuelo). Pasar de uno a
 * otro es un `renameTo` (atómico en el mismo directorio), así que un corte deja siempre un estado
 * recuperable: o el lote sigue en `sending` (se reintenta entero) o ya está borrado.
 *
 * **No es thread-safe**: lo usa un único hilo trabajador (ver [DestinationRecorder]).
 * Una línea truncada por un corte de energía se descarta al leer ([readLines]).
 */
class DestinationSpool(private val dir: File, private val maxPendingBytes: Long = MAX_PENDING_BYTES) {

    private val pending = File(dir, "pending.jsonl")
    private val sending = File(dir, "sending.jsonl")

    init {
        dir.mkdirs()
    }

    /** Devuelve las líneas que se han descartado por exceso de tamaño (0 normalmente). */
    fun append(line: String): Int {
        var dropped = 0
        if (pending.length() > maxPendingBytes) {
            dropped = readLines(pending).size
            pending.delete() // se descarta lo más antiguo; mejor perder historial que llenar disco
        }
        FileOutputStream(pending, true).use { it.write((line + "\n").toByteArray(Charsets.UTF_8)) }
        return dropped
    }

    fun hasWork(): Boolean = sending.exists() || (pending.exists() && pending.length() > 0)

    /**
     * Lote a subir. Si quedó uno a medias (`sending`) se devuelve ese mismo (reintento idempotente
     * porque el nombre remoto se fija con [batchName]). Si no, se promueve `pending`.
     */
    fun beginBatch(): List<String>? {
        if (!sending.exists()) {
            if (!pending.exists() || pending.length() == 0L) return null
            if (!pending.renameTo(sending)) return null
        }
        val lines = readLines(sending)
        if (lines.isEmpty()) {
            sending.delete()
            return null
        }
        return lines
    }

    fun commitBatch() {
        sending.delete()
    }

    fun pendingBytes(): Long = (if (pending.exists()) pending.length() else 0L) +
        (if (sending.exists()) sending.length() else 0L)

    private fun readLines(file: File): List<String> =
        file.readLines(Charsets.UTF_8).filter { it.startsWith("{") && it.endsWith("}") }

    companion object {
        const val MAX_PENDING_BYTES = 512L * 1024
    }
}
