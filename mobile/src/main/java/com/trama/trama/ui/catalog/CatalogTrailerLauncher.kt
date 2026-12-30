package com.trama.trama.ui.catalog

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.widget.Toast
import com.trama.trama.R
import com.trama.trama.data.model.catalog.CatalogItem

/**
 * "Tráiler" de la ficha de detalle (móvil y TV):
 *  - si el panel trae `youtube_trailer` ([youtubeVideoId]), abre ESE vídeo directamente;
 *  - si no, abre una búsqueda de YouTube con el título (y el año, si se conoce).
 * Se resuelve con ACTION_VIEW, así que lo recoge la app de YouTube si está instalada y, si no,
 * el navegador.
 */
object CatalogTrailerLauncher {

    fun open(context: Context, item: CatalogItem, youtubeVideoId: String? = null): Boolean {
        val uri = youtubeVideoId?.takeIf { it.isNotBlank() }?.let(::watchUri)
            ?: searchUri(context, item)
            ?: return false
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.catalog_trailer_no_app, Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun watchUri(videoId: String): Uri =
        "https://www.youtube.com/watch".toUri()
            .buildUpon()
            .appendQueryParameter("v", videoId)
            .build()

    private fun searchUri(context: Context, item: CatalogItem): Uri? {
        val title = item.name.trim()
        if (title.isBlank()) return null
        val year = item.year?.trim()?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
        val query = listOfNotNull(title, year, context.getString(R.string.catalog_option_trailer))
            .joinToString(" ")
        return "https://www.youtube.com/results".toUri()
            .buildUpon()
            .appendQueryParameter("search_query", query)
            .build()
    }
}
