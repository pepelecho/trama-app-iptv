package com.trama.trama.data.repository

import com.trama.trama.ui.home.model.HomeCarouselItem

/**
 * Regla del hero de inicio: **un contenido sin descripción válida no puede aparecer si existe al
 * menos otro elegible con descripción.** No cambia el algoritmo de selección (orden, prioridad de
 * novedades, aleatoriedad): solo acota el conjunto de candidatos/resultados según la descripción.
 *
 * Excepción (sin bucle infinito): si **ningún** elemento tiene descripción, se devuelve el conjunto
 * intacto y el hero funciona como antes.
 *
 * "Descripción válida" = no null, no vacía, no solo espacios ([String.isBlank]). El campo
 * `HomeCarouselItem.description` ya viene `trim()`-eado de `PlotSummaryFormatter.summarize`.
 */
internal object HeroDescriptionRule {

    fun isValidDescription(text: String?): Boolean = !text.isNullOrBlank()

    /**
     * Restringe [candidates] a los que tienen descripción. Si **ninguno** la tiene, los devuelve
     * todos (así el sorteo aleatorio de arriba siempre tiene de dónde elegir). No reordena ni
     * deduplica.
     */
    fun <T> narrowToDescribed(candidates: List<T>, hasDescription: (T) -> Boolean): List<T> =
        candidates.filter(hasDescription).ifEmpty { candidates }

    /**
     * Aplica la regla sobre la lista final del carrusel: si algún ítem tiene descripción válida,
     * se queda solo con esos (conservando su orden — es decir, la prioridad/aleatoriedad ya
     * resuelta); si ninguno la tiene, devuelve la lista tal cual.
     */
    fun preferItemsWithDescription(items: List<HomeCarouselItem>): List<HomeCarouselItem> =
        narrowToDescribed(items) { isValidDescription(it.description) }
}
