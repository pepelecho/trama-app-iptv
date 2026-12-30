package com.trama.trama.data.repository

/**
 * Identidad de un contenido a partir de su URL de reproducción (formato Xtream:
 * `.../movie/usuario/clave/<id>.<ext>`).
 *
 * El id debe ser EXACTAMENTE el último tramo de la ruta (sin extensión ni query). Antes se usaba
 * `url.contains(id)`: con ids cortos ("3", "4") cualquier URL los contiene (la clave, el usuario,
 * la extensión `.mp4`, otro id como `239`...), así que el historial emparejaba películas distintas
 * y copiaba la URL y el progreso de una en otra.
 */
internal object StreamUrlIdentity {

    fun referencesId(url: String, id: String?): Boolean {
        val wanted = id?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val lastSegment = url.substringBefore('?').trimEnd('/').substringAfterLast('/')
        return lastSegment.substringBeforeLast('.') == wanted
    }

    /**
     * `true` si [url] es una URL Xtream (último tramo numérico) de OTRO contenido distinto de [id].
     * Detecta las URLs equivocadas que dejó guardadas el emparejamiento antiguo por texto. Con
     * cualquier otra forma de URL (listas M3U, sin URL, id no numérico) no afirma nada.
     */
    fun contradictsId(url: String?, id: String?): Boolean {
        val wanted = id?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return false
        val clean = url?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val last = clean.substringBefore('?').trimEnd('/').substringAfterLast('/').substringBeforeLast('.')
        return last.isNotEmpty() && last.all(Char::isDigit) && last != wanted
    }
}
