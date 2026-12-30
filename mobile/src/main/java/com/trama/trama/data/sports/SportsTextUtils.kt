package com.trama.trama.data.sports

import java.text.Normalizer
import java.util.Locale

object SportsTextUtils {
    // Regex inmutables/thread-safe: se compilan una sola vez en vez de en cada llamada a
    // normalizar(), que se invoca muchas veces por cada emparejamiento de reglas destacadas.
    private val combiningDiacriticalsRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val nonAlphanumericRegex = Regex("[^a-zA-Z0-9 ]")

    private val sinonimos = mapOf(
        "athletic" to listOf("atletic"),
        "at. madrid" to listOf("atletico de madrid", "atletico madrid", "atletico", "atletico de"),
        "f1" to listOf("formula 1", "formula1"),
        "f2" to listOf("formula 2", "formula2"),
        "f3" to listOf("formula 3", "formula3"),
        "motogp" to listOf("moto gp"),
        "moto2" to listOf("moto 2"),
        "moto3" to listOf("moto 3")
    ).flatMap { (key, values) ->
        listOf(key to values) + values.map { value -> value to listOf(key) }
    }.groupBy({ it.first }, { it.second })
        .mapValues { entry -> entry.value.flatten().distinct() }

    // ya normalizados una sola vez: rehacerlo en cada llamada dejaba la TV ocupada más de un minuto
    private val normalizedSynonyms by lazy {
        sinonimos.map { (clave, lista) -> normalizar(clave) to lista.map { normalizar(it) } }
    }

    fun generarVariacionesSinonimos(query: String): List<String> {
        val normalizada = normalizar(query)
        val variantes = mutableSetOf(normalizada)
        normalizedSynonyms.forEach { (clave, lista) ->
            if (clave.startsWith(normalizada) || lista.any { it.startsWith(normalizada) }) {
                variantes.add(clave)
                variantes.addAll(lista)
            }
        }
        return variantes.toList()
    }

    fun normalizar(texto: String): String =
        Normalizer.normalize(texto, Normalizer.Form.NFD)
            .replace(combiningDiacriticalsRegex, "")
            .replace("ñ", "n")
            .replace(nonAlphanumericRegex, "")
            .lowercase(Locale.getDefault())
}
