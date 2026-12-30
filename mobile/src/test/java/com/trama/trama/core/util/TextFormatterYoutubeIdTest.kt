package com.trama.trama.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextFormatterYoutubeIdTest {

    @Test
    fun `id tal cual`() = assertEquals("zIy3ixhneCU", TextFormatter.youtubeVideoId("zIy3ixhneCU"))

    @Test
    fun `url completa en sus variantes`() {
        assertEquals("zIy3ixhneCU", TextFormatter.youtubeVideoId("https://www.youtube.com/watch?v=zIy3ixhneCU&t=10"))
        assertEquals("zIy3ixhneCU", TextFormatter.youtubeVideoId("https://youtu.be/zIy3ixhneCU"))
        assertEquals("zIy3ixhneCU", TextFormatter.youtubeVideoId("https://www.youtube.com/embed/zIy3ixhneCU?rel=0"))
    }

    @Test
    fun `vacio, placeholder o basura devuelven null`() {
        assertNull(TextFormatter.youtubeVideoId(null))
        assertNull(TextFormatter.youtubeVideoId(""))
        assertNull(TextFormatter.youtubeVideoId("null"))
        assertNull(TextFormatter.youtubeVideoId("no es un id"))
    }
}
