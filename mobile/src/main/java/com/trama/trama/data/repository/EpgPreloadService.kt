package com.trama.trama.data.repository

class EpgPreloadService(
    private val epgSourceRepository: EpgSourceRepository,
    private val tvEpgService: TvEpgService
) {

    /**
     * Retirada de la EPG a Room: ya no hace falta
     * "precalentar" ningún índice antes de consultar la guía — las consultas van directas a
     * Room. Se mantiene como no-op (en vez de eliminarla) porque `PlaylistEditorFragment.kt`
     * la sigue llamando y ese módulo está fuera de alcance por instrucción explícita.
     */
    @Suppress("UNUSED_PARAMETER")
    fun preloadPlaylist(playlistId: Long, userAgent: String?) {
        // Intencionadamente vacío.
    }

    suspend fun preloadSource(sourceId: Long, userAgent: String?) {
        val source = epgSourceRepository.getSourceById(sourceId) ?: return
        if (!source.enabled || source.url.isBlank()) return
        tvEpgService.preloadSource(source, userAgent)
    }
}
