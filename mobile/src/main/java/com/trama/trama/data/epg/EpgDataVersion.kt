package com.trama.trama.data.epg

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Reestructuración de la guía, Etapa 1: versión de los DATOS de programación en Room. Contador
 * monótono que avanza únicamente cuando una ingesta ha promovido programas nuevos a
 * `epg_programmes` (commit real y válido) y el matching proactivo posterior ha terminado (ver
 * `TvEpgService`). No avanza por un 304, una descarga o parseo fallidos, una validación
 * rechazada, un staging descartado ni un resultado obsoleto.
 *
 * Es un VALOR, no un evento: quien lo combine con su propio estado (canales cargados, ventana)
 * siempre ve la última versión aunque el salto ocurriera mientras no tenía nada cargado -- por
 * eso la guía nueva (Etapa 2) no necesitará una "gate" que recuerde revisiones perdidas.
 *
 * No sustituye a `EpgChannelResolver.indexRevisions` (que sigue funcionando exactamente igual
 * y decide si una resolución canal→EPG persistida es válida): solo dice "los programas
 * cambiaron, vuelve a consultar tu ventana". Los consumidores actuales de `indexRevisions` no
 * se migran en la Etapa 1.
 */
class EpgDataVersion {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun current(): Long = _version.value

    fun bump(): Long {
        _version.update { it + 1L }
        return _version.value
    }
}
