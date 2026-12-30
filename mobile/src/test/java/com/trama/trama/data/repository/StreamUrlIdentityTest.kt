package com.trama.trama.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamUrlIdentityTest {

    private val url = "https://provider.example.com/movie/demoUser1/demoPass1/239.mp4"

    @Test
    fun matchesWhenLastSegmentIsTheId() {
        assertTrue(StreamUrlIdentity.referencesId(url, "239"))
    }

    @Test
    fun ignoresQueryStringAndExtension() {
        assertTrue(StreamUrlIdentity.referencesId("https://h/movie/u/p/239.mkv?token=3", "239"))
    }

    @Test
    fun shortIdsDoNotMatchByContainedDigit() {
        // Regresión: Yara (id 3) y Una mente maravillosa (id 4) se emparejaban con la URL de
        // "La otra madre" porque "239.mp4" contiene el 3 y la URL entera contiene el 4.
        assertFalse(StreamUrlIdentity.referencesId(url, "3"))
        assertFalse(StreamUrlIdentity.referencesId(url, "4"))
        assertFalse(StreamUrlIdentity.referencesId(url, "23"))
        assertFalse(StreamUrlIdentity.referencesId(url, "39"))
    }

    @Test
    fun blankOrNullIdNeverMatches() {
        assertFalse(StreamUrlIdentity.referencesId(url, ""))
        assertFalse(StreamUrlIdentity.referencesId(url, null))
    }

    @Test
    fun detectsXtreamUrlBelongingToAnotherItem() {
        assertTrue(StreamUrlIdentity.contradictsId(url, "3"))
        assertTrue(StreamUrlIdentity.contradictsId(url, "4"))
    }

    @Test
    fun doesNotContradictItsOwnUrlOrUnknownShapes() {
        assertFalse(StreamUrlIdentity.contradictsId(url, "239"))
        assertFalse(StreamUrlIdentity.contradictsId(null, "3"))
        assertFalse(StreamUrlIdentity.contradictsId("", "3"))
        // Listas M3U: el último tramo no es un id numérico de Xtream, no se puede afirmar nada.
        assertFalse(StreamUrlIdentity.contradictsId("https://cdn.example/peli-yara.m3u8", "3"))
        assertFalse(StreamUrlIdentity.contradictsId(url, "abc123"))
    }
}
