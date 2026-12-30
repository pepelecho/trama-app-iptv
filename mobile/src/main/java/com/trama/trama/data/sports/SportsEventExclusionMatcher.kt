package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsFeaturedRule

object SportsEventExclusionMatcher {

    private val teamSeparator = Regex(" - | vs\\.? ")

    fun shouldExcludeForRule(
        liga: String,
        evento: String,
        rule: SportsFeaturedRule,
        genero: String = ""
    ): Boolean {
        val excludeYouth = rule.excluirJuveniles && !rule.terminaConInferior
        val excludeFemale = rule.excluirFemeninos && !ruleTargetsFemale(rule)
        return shouldExcludeEvent(liga, evento, excludeYouth, excludeFemale, genero)
    }

    fun shouldExcludeEvent(
        liga: String,
        evento: String,
        excludeYouth: Boolean,
        excludeFemale: Boolean,
        genero: String = ""
    ): Boolean {
        val league = SportsTextUtils.normalizar(liga)
        val event = SportsTextUtils.normalizar(evento)
        // cada equipo por separado: el «B» o la «F» del final puede ser del local
        val names = (listOf(liga) + evento.split(teamSeparator)).map { SportsTextUtils.normalizar(it).trim() }
        if (excludeYouth && matchesInferiorCategory(league, event, names)) return true
        if (excludeFemale && (genero == "F" || matchesFemaleCategory(league, event, names))) return true
        return false
    }

    private fun ruleTargetsFemale(rule: SportsFeaturedRule): Boolean {
        val suffix = SportsExclusionProvider.palabraFinalFemenino.trim()
        if (suffix.isEmpty()) return false
        val normalizedSuffix = SportsTextUtils.normalizar(suffix)
        return rule.torneo.endsWith(suffix, ignoreCase = true) ||
            rule.evento.endsWith(suffix, ignoreCase = true) ||
            SportsTextUtils.normalizar(rule.torneo).endsWith(normalizedSuffix) ||
            SportsTextUtils.normalizar(rule.evento).endsWith(normalizedSuffix)
    }

    private fun matchesInferiorCategory(league: String, event: String, names: List<String>): Boolean {
        if (containsKeywords(league, event, SportsExclusionProvider.excluirInferioresKeywords)) {
            return true
        }
        return SportsExclusionProvider.palabrasFinalesInferiores
            .map { SportsTextUtils.normalizar(it.trim()) }
            .filter { it.isNotEmpty() }
            .any { suffix -> endsWithWord(names, suffix) }
    }

    private fun matchesFemaleCategory(league: String, event: String, names: List<String>): Boolean {
        if (containsKeywords(league, event, SportsExclusionProvider.excluirFemeninosKeywords)) {
            return true
        }
        val suffix = SportsTextUtils.normalizar(SportsExclusionProvider.palabraFinalFemenino.trim())
        if (suffix.isEmpty()) return false
        return endsWithWord(names, suffix)
    }

    /** La letra suelta al final («Madrid B»), no cualquier palabra que acabe en ella («Betic»). */
    private fun endsWithWord(names: List<String>, word: String): Boolean =
        names.any { it.endsWith(" $word") }

    /** Son cientos de palabras: se normalizan una vez por lista, no en cada evento. */
    private val normalizedKeywords = java.util.concurrent.ConcurrentHashMap<List<String>, List<String>>()

    private fun normalized(keywords: List<String>): List<String> =
        normalizedKeywords.getOrPut(keywords) {
            keywords.map { SportsTextUtils.normalizar(it) }.filter { it.isNotEmpty() }
        }

    private fun containsKeywords(
        league: String,
        event: String,
        keywords: List<String>
    ): Boolean {
        val leagueText = " $league "
        val eventText = " $event "
        return normalized(keywords).any { exclusion ->
                (leagueText.contains(" $exclusion ") || eventText.contains(" $exclusion "))
        }
    }
}
