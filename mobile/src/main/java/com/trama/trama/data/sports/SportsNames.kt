package com.trama.trama.data.sports

/**
 * Nombres de deportes y competiciones en el idioma de la app. Solo para MOSTRAR: las reglas,
 * prioridades y filtros siguen guardados con el nombre en español, que es la clave.
 */
object SportsNames {

    @Volatile
    private var sports: Map<String, String> = emptyMap()

    @Volatile
    private var sportsByLocalName: Map<String, String> = emptyMap()

    @Volatile
    private var leagues: Map<String, String> = emptyMap()

    fun update(sports: Map<String, String>, leagues: Map<String, String>) {
        this.sports = sports
        sportsByLocalName = sports.entries.associate { it.value to it.key }
        this.leagues = leagues
    }

    fun clear() = update(emptyMap(), emptyMap())

    fun sport(name: String): String = sports[name] ?: name

    fun league(name: String): String = leagues[name] ?: name

    /** Vuelta al nombre en español de un deporte ya traducido (p. ej. guardado en Mi lista). */
    fun spanishSport(name: String): String = sportsByLocalName[name] ?: name
}
