package com.trama.trama.ui.player

import android.content.Context
import com.trama.trama.core.util.TramaLog
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.player.model.PlayerChannelItem
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Persiste en disco (caché de la app, no crítico) el catálogo completo de zapeo YA transformado
 * ([PlayerZapChannelLoader.loadAllChannels], sin tocar ese método) para que el reproductor pueda
 * arrancar con algo útil de inmediato en frío -- primer arranque de la app, o revisión de catálogo
 * recién invalidada, cuando la caché en memoria de [PlayerZapChannelLoader] todavía está vacía y
 * el escaneo completo (varias playlists, decenas de miles de canales) puede tardar medio minuto.
 *
 * No sustituye ese escaneo: solo ADELANTA su último resultado conocido mientras
 * [PlayerActivity.loadAllZapChannels] lo repite en segundo plano y sustituye/actualiza lo que
 * hubiera aquí en cuanto termina (ver [AppContainer.prewarmPlayerZapChannelCache]). Puede quedar
 * algo desactualizado entre una escritura y la siguiente (canal añadido/eliminado) -- aceptable,
 * porque siempre se reconcilia con el catálogo real poco después de leerse.
 *
 * Formato propio y versionado ([FORMAT_VERSION]), campo a campo. Antes era serialización Java
 * (`ObjectOutputStream`), que guarda los NOMBRES de clase: con R8 cambian entre compilaciones
 * (`ClassNotFoundException: z42` al leer lo escrito por otra build) y la caché fallaba justo en
 * el primer arranque tras instalar, obligando a recargar todo el catálogo en plena apertura del
 * primer canal. Un fichero de otra versión del formato simplemente se ignora.
 */
class PlayerZapCatalogDiskCache(private val appContext: Context) {

    private val file: File get() = File(appContext.cacheDir, FILE_NAME)

    suspend fun read(): List<PlayerChannelItem>? = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists()) return@withContext null
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != FORMAT_VERSION) {
                    TramaLog.d(TAG, "Caché en disco de otra versión del formato: se ignora")
                    return@withContext null
                }
                val count = input.readInt()
                List(count) { input.readChannel() }
            }
        }.getOrElse { error ->
            TramaLog.w(TAG, "No se pudo leer la caché en disco del catálogo de zapeo", error)
            null
        }
    }

    suspend fun write(channels: List<PlayerChannelItem>) = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = File(appContext.cacheDir, "$FILE_NAME.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(FORMAT_VERSION)
                output.writeInt(channels.size)
                channels.forEach { output.writeChannel(it) }
            }
            if (!tmp.renameTo(file)) {
                TramaLog.w(TAG, "No se pudo reemplazar la caché en disco del catálogo de zapeo")
            }
            File(appContext.cacheDir, LEGACY_FILE_NAME).delete()
        }.onFailure { error ->
            TramaLog.w(TAG, "No se pudo guardar la caché en disco del catálogo de zapeo", error)
        }
        Unit
    }

    private fun DataOutputStream.writeChannel(channel: PlayerChannelItem) {
        writeUTF(channel.channelId)
        writeUTF(channel.title)
        writeUTF(channel.programTitle)
        writeLongString(channel.programDescription)
        writeUTF(channel.programTime)
        writeUTF(channel.nextProgramTitle)
        writeUTF(channel.nextProgramTime)
        writeLong(channel.currentProgramStartEpochMs)
        writeLong(channel.currentProgramEndEpochMs)
        writeLongString(channel.streamUrl)
        writeInt(channel.streamUrlAlternatives.size)
        channel.streamUrlAlternatives.forEach { writeLongString(it) }
        writeNullable(channel.userAgent)
        writeLongString(channel.logoUrl)
        writeBoolean(channel.isFavorite)
        writeBoolean(channel.hasCatchup)
        writeBoolean(channel.playlistId != null)
        writeLong(channel.playlistId ?: 0L)
        writeNullable(channel.streamId)
        writeInt(channel.catchupArchiveDays)
        writeLong(channel.catchupArchiveStartMs)
        writeInt(channel.epgPrograms.size)
        channel.epgPrograms.forEach { program ->
            writeUTF(program.name)
            writeNullable(program.description)
            writeLong(program.startTime)
            writeLong(program.endTime)
            writeNullable(program.category)
        }
        writeUTF(channel.optionsKey)
    }

    private fun DataInputStream.readChannel(): PlayerChannelItem {
        val channelId = readUTF()
        val title = readUTF()
        val programTitle = readUTF()
        val programDescription = readLongString()
        val programTime = readUTF()
        val nextProgramTitle = readUTF()
        val nextProgramTime = readUTF()
        val currentProgramStart = readLong()
        val currentProgramEnd = readLong()
        val streamUrl = readLongString()
        val alternatives = List(readInt()) { readLongString() }
        val userAgent = readNullable()
        val logoUrl = readLongString()
        val isFavorite = readBoolean()
        val hasCatchup = readBoolean()
        val hasPlaylistId = readBoolean()
        val playlistIdRaw = readLong()
        val streamId = readNullable()
        val catchupArchiveDays = readInt()
        val catchupArchiveStartMs = readLong()
        val programs = List(readInt()) {
            TvProgram(
                name = readUTF(),
                description = readNullable(),
                startTime = readLong(),
                endTime = readLong(),
                category = readNullable()
            )
        }
        val optionsKey = readUTF()
        return PlayerChannelItem(
            channelId = channelId,
            title = title,
            programTitle = programTitle,
            programDescription = programDescription,
            programTime = programTime,
            nextProgramTitle = nextProgramTitle,
            nextProgramTime = nextProgramTime,
            currentProgramStartEpochMs = currentProgramStart,
            currentProgramEndEpochMs = currentProgramEnd,
            streamUrl = streamUrl,
            streamUrlAlternatives = alternatives,
            userAgent = userAgent,
            logoUrl = logoUrl,
            isFavorite = isFavorite,
            hasCatchup = hasCatchup,
            playlistId = if (hasPlaylistId) playlistIdRaw else null,
            streamId = streamId,
            catchupArchiveDays = catchupArchiveDays,
            catchupArchiveStartMs = catchupArchiveStartMs,
            epgPrograms = programs,
            optionsKey = optionsKey
        )
    }

    /** `writeUTF` se limita a 64 KB; descripciones y URLs largas van con longitud explícita. */
    private fun DataOutputStream.writeLongString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readLongString(): String {
        val bytes = ByteArray(readInt())
        readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun DataOutputStream.writeNullable(value: String?) {
        writeBoolean(value != null)
        if (value != null) writeLongString(value)
    }

    private fun DataInputStream.readNullable(): String? = if (readBoolean()) readLongString() else null

    private companion object {
        const val TAG = "PlayerZapCatalogDiskCache"
        /** Nombre nuevo: el fichero de serialización Java de versiones anteriores ya no se lee. */
        const val FILE_NAME = "player_zap_catalog.v2.cache"
        const val LEGACY_FILE_NAME = "player_zap_catalog.cache"
        const val MAGIC = 0x545A4350 // "TZCP"
        const val FORMAT_VERSION = 1
    }
}
