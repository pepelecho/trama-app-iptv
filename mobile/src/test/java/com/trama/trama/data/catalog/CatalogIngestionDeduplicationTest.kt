package com.trama.trama.data.catalog

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries
import com.trama.trama.data.model.playlists.ContentType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fase 4B (deduplicación): verifica el comportamiento real contra Room, no solo la fórmula en
 * aislado — la garantía de "primera aparición" depende de que el estado de deduplicación
 * ([CatalogIngestionSink.seenMovieIdentities]/`seenEpisodeUrls`) persista a través de toda la
 * importación, algo que un test puramente unitario de la fórmula no puede demostrar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CatalogIngestionDeduplicationTest {

    private lateinit var db: TramaDatabase
    private val playlistId = 1L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            TramaDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun newSink() = CatalogIngestionSink(
        playlistId, db, db.channelDao(), db.movieDao(), db.seriesDao(), db.episodeDao()
    )

    private fun channel(name: String, url: String) =
        AnalyzedItem(name = name, type = ContentType.LIVE, url = url)

    private fun movie(name: String, streamId: String?, url: String?) =
        AnalyzedItem(name = name, type = ContentType.MOVIE, streamId = streamId, url = url)

    private fun episode(name: String, url: String) =
        AnalyzedItem(name = name, type = ContentType.SERIES, url = url)

    private fun series(name: String, identity: String, episodes: List<AnalyzedItem>) =
        AnalyzedSeries(name = name, episodes = episodes, identity = identity)

    @Test
    fun channels_areNeverDeduplicatedByUrl() = runBlocking {
        val sink = newSink()
        sink.appendChannel(channel("Canal A", "URL_A"))
        sink.appendChannel(channel("Canal B", "URL_A"))
        sink.appendChannel(channel("Canal C", "URL_B"))
        sink.finish()

        assertEquals(3, db.channelDao().countByPlaylist(playlistId))
    }

    @Test
    fun movies_xtream_keepOnlyFirstOccurrenceOfEachStreamId() = runBlocking {
        // Xtream: identidad = streamId (la URL real se calcula a partir de él, nunca es un campo
        // propio) — deduplicar "por URL" en Xtream equivale a deduplicar por este mismo streamId.
        val sink = newSink()
        sink.appendMovie(movie("Pelicula A", streamId = "100", url = null))
        sink.appendMovie(movie("Pelicula B (duplicada)", streamId = "100", url = null))
        sink.appendMovie(movie("Pelicula C", streamId = "200", url = null))
        sink.finish()

        assertEquals(2, db.movieDao().countByPlaylist(playlistId))
        val kept = db.movieDao().getByPlaylist(playlistId, 10, 0).map { it.name }.toSet()
        assertEquals(setOf("Pelicula A", "Pelicula C"), kept)
    }

    @Test
    fun movies_m3u_keepOnlyFirstOccurrenceOfEachUrl_respectingPlaylistOrder() = runBlocking {
        val sink = newSink()
        sink.appendMovie(movie("Pelicula A", streamId = null, url = "URL_X"))
        sink.appendMovie(movie("Pelicula B", streamId = null, url = "URL_Y"))
        sink.appendMovie(movie("Pelicula C (duplicada)", streamId = null, url = "URL_X"))
        sink.finish()

        assertEquals(2, db.movieDao().countByPlaylist(playlistId))
        // La primera aparición de URL_X (Pelicula A) es la que sobrevive, no la tercera entrada.
        val kept = db.movieDao().getByPlaylist(playlistId, 10, 0).map { it.name }.toSet()
        assertEquals(setOf("Pelicula A", "Pelicula B"), kept)
    }

    @Test
    fun series_withDuplicateEpisodeUrl_staysAsOneSeries_duplicateEpisodeDiscarded() = runBlocking {
        val sink = newSink()
        sink.appendSeries(
            series(
                name = "Serie X",
                identity = "Serie X",
                episodes = listOf(
                    episode("Episodio 1", "URL_A"),
                    episode("Episodio 2", "URL_B"),
                    episode("Episodio 3 (duplicado)", "URL_A")
                )
            )
        )
        sink.finish()

        assertEquals(1, db.seriesDao().countByPlaylist(playlistId))
        val seriesRow = db.seriesDao().getByPlaylist(playlistId, 10, 0).single()
        val episodes = db.episodeDao().getBySeries(playlistId, seriesRow.seriesId)
        assertEquals(2, episodes.size)
        assertEquals(setOf("Episodio 1", "Episodio 2"), episodes.map { it.name }.toSet())
    }

    @Test
    fun multipleSeries_areNotCountedAsEpisodeUrls() = runBlocking {
        val sink = newSink()
        sink.appendSeries(
            series("Serie X", identity = "Serie X", episodes = listOf(episode("Ep1", "URL_A"), episode("Ep2", "URL_B")))
        )
        sink.appendSeries(
            series("Serie Y", identity = "Serie Y", episodes = listOf(episode("Ep1", "URL_C")))
        )
        sink.finish()

        // 2 series, no "3 URLs de episodio" ni "2 episodios contados como series".
        assertEquals(2, db.seriesDao().countByPlaylist(playlistId))
    }
}
