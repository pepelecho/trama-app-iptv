package com.trama.trama.data.remote.xtream

import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStream
import java.io.InputStreamReader

internal object XtreamJsonStreaming {

    fun forEachObjectInArray(
        inputStream: InputStream,
        action: String?,
        onElement: (JsonReader) -> Unit
    ) {
        JsonReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
            when (reader.peek()) {
                JsonToken.BEGIN_ARRAY -> consumeObjectArray(reader, onElement)
                JsonToken.BEGIN_OBJECT -> consumeWrappedArray(reader, action, onElement)
                else -> throw XtreamApiClient.XtreamConnectionException(
                    "Respuesta inesperada del servidor Xtream"
                )
            }
        }
    }

    private fun consumeWrappedArray(
        reader: JsonReader,
        action: String?,
        onElement: (JsonReader) -> Unit
    ) {
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            when {
                action != null && name == action && reader.peek() == JsonToken.BEGIN_ARRAY -> {
                    consumeObjectArray(reader, onElement)
                }
                reader.peek() == JsonToken.BEGIN_OBJECT -> onElement(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
    }

    private fun consumeObjectArray(reader: JsonReader, onElement: (JsonReader) -> Unit) {
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                onElement(reader)
            } else {
                reader.skipValue()
            }
        }
        reader.endArray()
    }

    fun readOptionalString(reader: JsonReader): String? = when (reader.peek()) {
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        JsonToken.STRING -> reader.nextString()
        JsonToken.NUMBER -> reader.nextString()
        JsonToken.BOOLEAN -> reader.nextBoolean().toString()
        else -> {
            reader.skipValue()
            null
        }
    }

    fun readStreamId(reader: JsonReader): String? = when (reader.peek()) {
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        JsonToken.NUMBER -> reader.nextLong().toString()
        JsonToken.STRING -> reader.nextString().trim().takeIf { it.isNotEmpty() }
        else -> {
            reader.skipValue()
            null
        }
    }

    fun readListOrder(reader: JsonReader, fallbackIndex: Int): Int {
        return when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                fallbackIndex
            }
            JsonToken.NUMBER -> reader.nextInt()
            JsonToken.STRING -> reader.nextString().toIntOrNull() ?: fallbackIndex
            else -> {
                reader.skipValue()
                fallbackIndex
            }
        }
    }

    fun readCatalogExtra(reader: JsonReader, key: String, extras: MutableMap<String, String>) {
        // Xtream suele enviar backdrop_path como array de URLs; si lo tratamos como string se pierde.
        if (key == "backdrop_path" && reader.peek() == JsonToken.BEGIN_ARRAY) {
            readFirstUrlFromArray(reader)?.let { extras[key] = it }
            return
        }
        readOptionalString(reader)?.takeIf { it.isNotBlank() }?.let { extras[key] = it }
    }

    /** Primera URL no vacía de un array JSON (p. ej. backdrop_path de get_vod_streams). */
    fun readFirstUrlFromArray(reader: JsonReader): String? {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            return readOptionalString(reader)?.takeIf { it.isNotBlank() }
        }
        reader.beginArray()
        var first: String? = null
        while (reader.hasNext()) {
            val value = readOptionalString(reader)?.takeIf { it.isNotBlank() }
            if (first == null && value != null) {
                first = value
            }
        }
        reader.endArray()
        return first
    }

    fun readArchiveFlag(reader: JsonReader): String = when (reader.peek()) {
        JsonToken.NULL -> {
            reader.nextNull()
            "0"
        }
        JsonToken.BOOLEAN -> if (reader.nextBoolean()) "1" else "0"
        JsonToken.NUMBER -> if (reader.nextInt() > 0) "1" else "0"
        JsonToken.STRING -> {
            val value = reader.nextString().trim()
            when {
                value == "1" || value.equals("true", ignoreCase = true) -> "1"
                value.toIntOrNull()?.let { it > 0 } == true -> "1"
                else -> "0"
            }
        }
        else -> {
            reader.skipValue()
            "0"
        }
    }
}
