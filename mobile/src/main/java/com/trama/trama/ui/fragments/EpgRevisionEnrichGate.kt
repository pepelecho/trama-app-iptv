package com.trama.trama.ui.fragments

/**
 * Trama (H4, aislado de H1/H2): estado de la corrección de la carrera entre
 * `TvEpgService.indexRevisions` y `TvViewModel.loadedEntries`, extraído a una clase pura (sin
 * corrutinas ni dependencias de Room/Android) para poder probarlo con un test JVM normal --
 * [TvViewModel] es un `ViewModel` real con siete dependencias concretas (Room/Context de por
 * medio) y sin Robolectric en este módulo no se puede instanciar en un test, así que el ÚNICO
 * trozo que hacía falta demostrar (la carrera) se aisló aquí, igual que `pageAllChannels` se
 * extrajo de `TvGuideRepository` para H1.
 *
 * Antes de esta corrección, una revisión "EPG READY" que llegaba mientras `loadedEntries` estaba
 * vacío (justo entre `resetCategoryState()` y que `appendNextBatch()` la rellenara de nuevo, ver
 * `TvViewModel.startCategory()`) se descartaba sin más. Como `indexRevisions` es un `StateFlow`
 * que solo emite en cambios reales, si esa ventana vacía coincidía con un refresco EPG de fondo,
 * la revisión se perdía para siempre: los canales recién cargados quedaban con `epgLoaded=true`
 * pero datos ya obsoletos hasta el PRÓXIMO refresco real (podían pasar horas, o no volver a
 * ocurrir para esa fuente).
 */
internal class EpgRevisionEnrichGate {
    private var lastAppliedRevision = -1L
    private var pendingRevision: Long? = null

    /**
     * Llamar cuando `indexRevisions` emite. Si ya hay canales cargados, decide si la revisión es
     * nueva de verdad (y la marca como aplicada) devolviéndola; si no es más nueva que la última
     * aplicada, la ignora (`null`). Si NO hay canales cargados todavía, la recuerda para
     * [consumePendingRevision] y devuelve `null` -- nunca se pierde en silencio.
     */
    fun onRevisionEmitted(revision: Long, hasLoadedEntries: Boolean): Long? {
        if (!hasLoadedEntries) {
            pendingRevision = revision
            return null
        }
        return applyIfNewer(revision)
    }

    /**
     * Llamar justo después de que `loadedEntries` vuelva a tener contenido (tras
     * `appendNextBatch()` en `startCategory()`). Devuelve la revisión pendiente a aplicar si
     * había una guardada por [onRevisionEmitted], o `null` si no había ninguna.
     */
    fun consumePendingRevision(): Long? {
        val revision = pendingRevision ?: return null
        pendingRevision = null
        return applyIfNewer(revision)
    }

    private fun applyIfNewer(revision: Long): Long? {
        if (revision <= lastAppliedRevision) return null
        lastAppliedRevision = revision
        return revision
    }
}
