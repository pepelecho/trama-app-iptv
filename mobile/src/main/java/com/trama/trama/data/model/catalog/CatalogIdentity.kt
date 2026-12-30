package com.trama.trama.data.model.catalog

/**
 * Única fuente de verdad para calcular el id persistente de un contenido, compartida por
 * [com.trama.trama.data.mapper.CatalogItemMapper] (ruta en memoria, recién analizado) y
 * [com.trama.trama.data.local.mapper.CatalogEntityMappers] (ruta Room). Antes cada uno tenía su
 * propia fórmula de fallback (`"$name|$listOrder"` en un caso, `url ?: "$name|$listOrder"` en el
 * otro), lo que podía darle IDs distintos al mismo contenido según por qué camino pasara.
 *
 * `listOrder`/`num` (posición actual dentro de la categoría) y `categoryId` quedan fuera a
 * propósito: son datos que el proveedor puede cambiar en cualquier refresco sin que el contenido
 * deje de ser el mismo, así que no pueden formar parte de una identidad persistente. Lo mismo para
 * `name`: puede repetirse entre contenidos distintos y puede cambiar (incluida la sustitución por
 * el título enriquecido de TMDB/panel en la ficha).
 *
 * Cuando no hay ninguna señal fiable, estas funciones devuelven `null` — el llamador decide NO
 * insertar ese contenido (ver `CatalogItemMapper`/`CatalogEntityMappers`) en vez de inventar un id
 * técnico que aparente una estabilidad que no existe.
 */
object CatalogIdentity {

    /**
     * Película: `stream_id` real del proveedor si existe: es la clave interna que el panel usa
     * para servir el archivo, sobrevive a un cambio de categoría/orden/nombre. Si falta (típico de
     * M3U, que no tiene ese concepto), se usa la `url` — en Xtream no aporta nada por separado (se
     * calcula a partir del propio `stream_id`), pero en M3U es la única señal real disponible y
     * casi siempre existe (una entrada M3U sin URL no es reproducible de por sí).
     */
    fun movieId(streamId: String?, url: String?): String? =
        streamId?.trim()?.takeIf { it.isNotBlank() }
            ?: url?.trim()?.takeIf { it.isNotBlank() }

    /**
     * Serie Xtream: `series_id` real si existe. Si no, el nombre EXACTO recibido del proveedor,
     * carácter por carácter — sin recortar espacios, sin normalizar mayúsculas/minúsculas, sin
     * quitar símbolos ni palabras. Es una decisión deliberada, no un descuido: cualquier
     * transformación (incluido un simple `.trim()`) podría hacer que dos títulos que el
     * proveedor SÍ considera distintos ("Serie" vs "Serie " intencional, por raro que sea)
     * colisionaran. Si el proveedor cambia el nombre exacto más adelante, se acepta que esa serie
     * pueda aparecer como una nueva identidad — no hay forma fiable de evitarlo sin `series_id`.
     */
    fun xtreamSeriesId(seriesId: String?, exactName: String): String =
        seriesId?.takeIf { it.isNotBlank() } ?: exactName

    /**
     * Serie M3U: el nombre EXACTO de la serie
     * ([com.trama.trama.data.analysis.SeriesEpisodeInfo.exactSeriesName] — el título original con
     * solo el patrón de temporada/episodio recortado, SIN el recorte/limpieza adicional que sí
     * lleva el nombre usado para agrupar episodios). Es deliberadamente distinto del valor que
     * [com.trama.trama.data.repository.PlaylistAnalyzer.groupSeries] usa para decidir qué
     * episodios van juntos — esa agrupación necesita un nombre "limpio" para ser fiable, pero ese
     * mismo recorte no debe filtrarse a la identidad persistente. Esta función no aplica ninguna
     * transformación propia. No se usa URL/streamId de episodio como respaldo: identifican al
     * episodio, no a la serie.
     */
    fun m3uSeriesId(exactSeriesName: String): String = exactSeriesName
}
