package com.trama.trama.ui.player

import android.content.Context
import android.content.Intent
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.repository.WatchHistoryRepository

object VodPlayerIntent {

    const val EXTRA_VIDEO_URL = "VOD_VIDEO_URL"
    const val EXTRA_USER_AGENT = "VOD_USER_AGENT"
    const val EXTRA_TITLE = "VOD_TITLE"
    const val EXTRA_CATALOG_ITEM = "VOD_CATALOG_ITEM"
    const val EXTRA_RESUME_PROGRESS = "VOD_RESUME_PROGRESS"
    const val EXTRA_RESUME_POSITION_MS = "VOD_RESUME_POSITION_MS"
    const val EXTRA_RECORDING_ID = "VOD_RECORDING_ID"

    /** "Reproducir con motor alternativo": esta sesión usa el motor CONTRARIO al configurado
     *  (Media3 ↔ LibVLC). No cambia el ajuste del usuario; todo lo demás (reanudar, historial,
     *  subtítulos...) es la reproducción normal. */
    const val EXTRA_USE_ALTERNATE_ENGINE = "VOD_USE_ALTERNATE_ENGINE"

    /** Este VOD/grabación se reabrió al ARRANCAR la app porque se cerró viéndolo (ver
     *  LastChannelLauncher): al pulsar Atrás se salta al último canal en directo. */
    const val EXTRA_STARTUP_RESUME = "VOD_STARTUP_RESUME"

    fun create(
        context: Context,
        videoUrl: String,
        userAgent: String? = null,
        title: String? = null,
        catalogItem: CatalogItem? = null,
        resumeProgress: Float = 0f,
        resumePositionMs: Long = 0L,
        recordingId: Long? = null,
        useAlternateEngine: Boolean = false,
        startupResume: Boolean = false
    ): Intent = Intent(context, VodPlayerActivity::class.java).apply {
        if (startupResume) putExtra(EXTRA_STARTUP_RESUME, true)
        putExtra(EXTRA_VIDEO_URL, videoUrl)
        putExtra(EXTRA_USER_AGENT, userAgent)
        putExtra(EXTRA_TITLE, title)
        catalogItem?.let { putExtra(EXTRA_CATALOG_ITEM, it) }
        recordingId?.let { putExtra(EXTRA_RECORDING_ID, it) }
        if (useAlternateEngine) putExtra(EXTRA_USE_ALTERNATE_ENGINE, true)
        if (resumePositionMs >= WatchHistoryRepository.MIN_RESUME_POSITION_MS) {
            putExtra(EXTRA_RESUME_POSITION_MS, resumePositionMs)
        } else if (resumeProgress > 0f) {
            putExtra(EXTRA_RESUME_PROGRESS, resumeProgress)
        }
    }
}
