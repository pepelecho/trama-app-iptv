package com.trama.trama.core.util

import com.trama.trama.data.local.enums.LogoPriority

object ChannelLogoResolver {

    /**
     * Logo de un canal del usuario. Con [LogoPriority.PLAYLIST_FIRST] (el valor por defecto) manda
     * SOLO el logo de la lista: un canal sin logo devuelve vacío y la UI pinta `image_not_found`.
     *
     * Antes caía al icono del canal EPG. Varios canales de la lista pueden compartir canal EPG
     * (mismo tvg-id: variantes HD/FHD, o un canal añadido a mano reutilizando la EPG de otro), así
     * que un canal SIN logo aparecía con el logo de OTRO canal, como si fuera ese -- y sin que el
     * usuario hubiera pedido logos de la EPG. Quien quiera los iconos de la EPG (p. ej. una lista
     * sin logos) lo elige con [LogoPriority.EPG_FIRST], que sí cae al logo de la lista si la EPG
     * no trae icono. Misma regla que `SearchRepository.programLogo`.
     */
    fun resolve(
        playlistLogo: String?,
        epgIconUrl: String?,
        priority: LogoPriority
    ): String {
        val playlist = playlistLogo?.trim().orEmpty()
        val epg = epgIconUrl?.trim().orEmpty()

        return when (priority) {
            LogoPriority.EPG_FIRST -> epg.ifBlank { playlist }
            LogoPriority.PLAYLIST_FIRST -> playlist
        }
    }
}
