package com.trama.trama.data.catalog

/**
 * Contadores de diagnóstico, exclusivos del hilo de escritura de [CatalogIngestionSink] (nunca
 * hay dos lotes mapeándose a la vez), para desglosar `mapMs` — que la instrumentación de
 * [CatalogImportMetrics] ya mide como un único número — en sus dos partes potencialmente caras:
 * `CatalogTitleNormalizer.normalize()` (NFD + regex) y `encodeExtras()` (construcción y
 * serialización del JSON de atributos extra). Solo lectura/escritura desde ese hilo: no hace
 * falta sincronización adicional más allá de la visibilidad de memoria.
 */
object CatalogMapperMetrics {
    @Volatile var normalizeMs: Long = 0L
    @Volatile var encodeExtrasMs: Long = 0L

    fun reset() {
        normalizeMs = 0L
        encodeExtrasMs = 0L
    }
}
