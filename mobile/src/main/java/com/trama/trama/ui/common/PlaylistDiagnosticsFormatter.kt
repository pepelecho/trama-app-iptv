package com.trama.trama.ui.common

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.model.playlists.PlaylistContentDiagnostics

/**
 * Texto de la fila de diagnóstico del editor de listas ("10 canales, 230 películas, 40 series"),
 * compartido entre móvil y TV para que las dos plataformas muestren exactamente el mismo formato.
 */
object PlaylistDiagnosticsFormatter {

    fun format(context: Context, diagnostics: PlaylistContentDiagnostics): String {
        val resources = context.resources
        val channels = resources.getQuantityString(
            R.plurals.playlist_editor_diagnostics_channels, diagnostics.channels, diagnostics.channels
        )
        val movies = resources.getQuantityString(
            R.plurals.playlist_editor_diagnostics_movies, diagnostics.movies, diagnostics.movies
        )
        val series = resources.getQuantityString(
            R.plurals.playlist_editor_diagnostics_series, diagnostics.series, diagnostics.series
        )
        return context.getString(R.string.playlist_editor_diagnostics_summary, channels, movies, series)
    }
}
