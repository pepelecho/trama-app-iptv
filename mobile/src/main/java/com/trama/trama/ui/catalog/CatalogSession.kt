package com.trama.trama.ui.catalog

import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.catalog.model.CatalogSnapshot

object CatalogSession {

    private val snapshots = mutableMapOf<CatalogKind, CatalogSnapshot>()
    private val cacheKeys = mutableMapOf<CatalogKind, Long>()

    fun update(snapshot: CatalogSnapshot) {
        snapshots[snapshot.kind] = snapshot
        cacheKeys[snapshot.kind] = snapshot.cacheKey
    }

    fun get(kind: CatalogKind): CatalogSnapshot? = snapshots[kind]

    fun needsRefresh(kind: CatalogKind, cacheKey: Long): Boolean {
        return cacheKeys[kind] != cacheKey || snapshots[kind] == null
    }

    fun invalidateAll() {
        snapshots.clear()
        cacheKeys.clear()
    }

    fun findItem(kind: CatalogKind, id: String) = snapshots[kind]?.findById(id)
}
