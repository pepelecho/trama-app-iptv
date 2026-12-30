package com.trama.trama.data.sports

/** Los deportes solo se eligen de la lista de la API: uno escrito a mano nunca tendría eventos. */
object SportsCatalogMatch {

    /** Nombres de [catalog] que corresponden a [input] (sin mirar tildes, mayúsculas ni idioma). */
    fun onlyListed(input: List<String>, catalog: List<String>): List<String> {
        val listed = mutableMapOf<String, String>()
        catalog.forEach {
            listed[SportsTextUtils.normalizar(it)] = it
            listed[SportsTextUtils.normalizar(SportsNames.sport(it))] = it
        }
        return input.mapNotNull { listed[SportsTextUtils.normalizar(it.trim())] }.distinct()
    }
}
