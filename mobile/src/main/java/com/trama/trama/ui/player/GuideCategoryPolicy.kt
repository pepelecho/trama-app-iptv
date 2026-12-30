package com.trama.trama.ui.player

import com.trama.trama.data.model.tv.TvGuideConstants

/**
 * Reglas puras sobre el GRUPO de la guía desde el que se ve el canal activo (ver
 * `ActiveChannelState.guideCategoryId` y `LastPlayedChannelStore.saveGuideCategory`).
 */
object GuideCategoryPolicy {

    /**
     * Grupo que el reproductor debe guardar al empezar a sonar un canal en directo.
     *
     * Si recibió una categoría inicial por Intent y aún se está resolviendo en segundo plano
     * ([initialResolved] = false), `currentZapCategoryId` todavía vale su valor por defecto («Todos
     * los canales»): guardarlo borraría el grupo persistido. Se guarda la categoría inicial.
     */
    fun toPersist(initialCategoryId: String?, initialResolved: Boolean, currentZapCategoryId: String): String {
        val initial = initialCategoryId?.trim()?.takeIf { it.isNotEmpty() }
        return if (initial != null && !initialResolved) initial else currentZapCategoryId
    }

    /**
     * Grupo que debe pasar al reproductor el arranque automático del último canal («Reproducir
     * último canal» al volver de la suspensión o al reiniciar): el guardado. «Todos los canales» o
     * vacío = sin categoría concreta (null), que es el comportamiento de siempre.
     */
    fun forAutoStart(savedCategoryId: String?): String? =
        savedCategoryId?.trim()?.takeIf { it.isNotEmpty() && it != TvGuideConstants.ALL_CHANNELS_ID }
}
