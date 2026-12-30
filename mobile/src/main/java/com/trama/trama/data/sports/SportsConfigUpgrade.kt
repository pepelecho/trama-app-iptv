package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsFeaturedRule

/**
 * Pasa la configuración guardada con la API antigua a los nombres de la nueva: «Fútbol español» e
 * «internacional» son ahora «Fútbol», y el motor se reparte en «Fórmula 1», «MotoGP» y «Motor».
 * Se puede aplicar tantas veces como se quiera (también tras restaurar una copia antigua).
 */
object SportsConfigUpgrade {

    private const val FOOTBALL = "Fútbol"
    private const val FORMULA_1 = "Fórmula 1"
    private const val MOTOGP = "MotoGP"
    private val oldFootball = setOf("futbol espanol", "futbol internacional")
    private val oldTeamNames = mapOf("at madrid" to "Atlético de Madrid")

    /** Para las listas de deportes (prioridad y filtro). */
    fun sportNames(names: List<String>): List<String> {
        // sin los nombres antiguos de fútbol la lista ya es nueva: no se vuelve a meter nada
        if (names.none { it.isOldFootball() }) return names
        return names.flatMap { name ->
            when {
                name.isOldFootball() -> listOf(FOOTBALL)
                name == "Motor" -> listOf(name, FORMULA_1, MOTOGP)
                else -> listOf(name)
            }
        }.distinct()
    }

    fun rules(rules: List<SportsFeaturedRule>): List<SportsFeaturedRule> =
        rules.map { upgrade(it) }
            .distinctBy { listOf(it.deporte, it.torneo, it.evento, it.excluirJuveniles, it.excluirFemeninos) }

    private fun upgrade(rule: SportsFeaturedRule): SportsFeaturedRule {
        val event = oldTeamNames[SportsTextUtils.normalizar(rule.evento).trim()] ?: rule.evento
        val tournament = SportsTextUtils.normalizar(rule.torneo).trim()
        val motor = rule.deporte.equals("Motor", ignoreCase = true)
        return when {
            rule.deporte.isOldFootball() -> rule.copy(deporte = FOOTBALL, evento = event)
            motor && tournament in setOf("f1", "formula 1") -> rule.copy(deporte = FORMULA_1, torneo = "")
            motor && tournament in setOf("motogp", "moto gp") -> rule.copy(deporte = MOTOGP, torneo = "")
            else -> rule
        }
    }

    private fun String.isOldFootball(): Boolean = SportsTextUtils.normalizar(this).trim() in oldFootball
}
