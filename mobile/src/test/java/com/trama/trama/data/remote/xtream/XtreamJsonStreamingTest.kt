package com.trama.trama.data.remote.xtream

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class XtreamJsonStreamingTest {

    @Test
    fun forEachObjectInArray_parsesTopLevelArray() {
        val json = """
            [
              {"name":"Movie A","stream_id":1,"category_id":"10","num":2},
              {"name":"Movie B","stream_id":"2","category_id":"11"}
            ]
        """.trimIndent()

        val names = mutableListOf<String>()
        val streamIds = mutableListOf<String?>()

        XtreamJsonStreaming.forEachObjectInArray(
            ByteArrayInputStream(json.toByteArray()),
            action = "get_vod_streams"
        ) { reader ->
            reader.beginObject()
            var name = ""
            var streamId: String? = null
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "name" -> name = XtreamJsonStreaming.readOptionalString(reader).orEmpty()
                    "stream_id" -> streamId = XtreamJsonStreaming.readStreamId(reader)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            names += name
            streamIds += streamId
        }

        assertEquals(listOf("Movie A", "Movie B"), names)
        assertEquals(listOf("1", "2"), streamIds)
    }

    @Test
    fun forEachObjectInArray_parsesWrappedArray() {
        val json = """
            {
              "get_vod_streams": [
                {"name":"Movie A","stream_id":1}
              ]
            }
        """.trimIndent()

        val names = mutableListOf<String>()

        XtreamJsonStreaming.forEachObjectInArray(
            ByteArrayInputStream(json.toByteArray()),
            action = "get_vod_streams"
        ) { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "name" -> names += XtreamJsonStreaming.readOptionalString(reader).orEmpty()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }

        assertEquals(listOf("Movie A"), names)
    }
}
