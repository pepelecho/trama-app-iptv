package com.trama.trama.data.remote.tmdb

import org.junit.Assert.assertEquals
import org.junit.Test

class TmdbApiUrlsTest {

    private val base = "https://gist.githubusercontent.com/pepelecho/ca9cd6d68f5443503734e451cd857915/raw"

    @Test
    fun cadaIdiomaLeeSuArchivoDelGist() {
        assertEquals("$base/es_tmdb.json", TmdbApiUrls.feedUrlFor("es"))
        assertEquals("$base/de_tmdb.json", TmdbApiUrls.feedUrlFor("DE"))
        assertEquals("$base/en_tmdb.json", TmdbApiUrls.feedUrlFor("ja"))
    }
}
