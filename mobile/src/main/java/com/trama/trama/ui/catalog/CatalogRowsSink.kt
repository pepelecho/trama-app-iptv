package com.trama.trama.ui.catalog

import com.trama.trama.data.model.catalog.CatalogSnapshot

/**
 * Contrato que [CatalogBrowseHelper] usa para volcar un [CatalogSnapshot] en filas de UI, sin
 * saber si el destino es la lista vertical de móvil ([CatalogBrowseCoordinator]) o las filas
 * horizontales de TV ([com.trama.trama.ui.androidtv.catalog.TvCatalogRowsCoordinator]) — toda la
 * carga de datos (snapshot, reintentos, caché de sesión, observadores de Mi lista/historial) es
 * compartida; solo cambia cómo se pintan.
 */
interface CatalogRowsSink {
    fun rowsAreEmpty(): Boolean
    fun bind(snapshot: CatalogSnapshot)
    suspend fun bindAndWait(snapshot: CatalogSnapshot)
    fun ensureCategoriesLoaded()
    fun refreshPlaybackProgress()
    fun refreshMyListRow()
    fun destroy()
}
