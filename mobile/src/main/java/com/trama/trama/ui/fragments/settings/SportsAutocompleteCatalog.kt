package com.trama.trama.ui.fragments.settings

import com.trama.trama.data.sports.SportsNames
import com.trama.trama.data.model.sports.SportsCatalogItem
import com.trama.trama.data.model.sports.SportsLeagueRecord
import com.trama.trama.data.model.sports.SportsTeamRecord
import com.trama.trama.data.sports.SportsTextUtils

enum class SportsAutocompleteKind {
    TEAM,
    LEAGUE,
    SPORT
}

data class SportsAutocompleteItem(
    val id: String,
    val label: String,
    val displayName: String,
    val sports: List<String>,
    val tournament: String,
    val teamOrPlayer: String,
    val imageUrl: String?,
    val kind: SportsAutocompleteKind,
    private val searchTerms: List<String>
) {
    private val normalizedTerms by lazy { searchTerms.map { SportsTextUtils.normalizar(it) } }

    fun matches(query: String): Boolean {
        if (query.isBlank()) return true
        val normalizedQuery = SportsTextUtils.normalizar(query)
        return normalizedTerms.any { it.contains(normalizedQuery) }
    }
}

object SportsAutocompleteCatalog {
    fun fromSports(items: List<SportsCatalogItem>): List<SportsAutocompleteItem> =
        items.map { sport ->
            SportsAutocompleteItem(
                id = sport.name,
                label = SportsNames.sport(sport.name),
                displayName = SportsNames.sport(sport.name),
                sports = listOf(sport.name),
                tournament = "",
                teamOrPlayer = "",
                imageUrl = sport.logo,
                kind = SportsAutocompleteKind.SPORT,
                searchTerms = listOf(sport.name, SportsNames.sport(sport.name)).distinct()
            )
        }

    fun fromTeams(teams: List<SportsTeamRecord>): List<SportsAutocompleteItem> =
        teams.map(::teamToAutocompleteItem)

    private fun teamToAutocompleteItem(team: SportsTeamRecord): SportsAutocompleteItem {
        val sports = team.deporte.filter { it.isNotBlank() }
        return SportsAutocompleteItem(
            id = team.storageId,
            label = formatLabel(team.nombre, sports),
            displayName = team.nombre,
            sports = sports,
            tournament = team.ligaIds.firstOrNull().orEmpty(),
            teamOrPlayer = team.traducirA.ifBlank { team.equipo },
            imageUrl = team.imagen,
            kind = SportsAutocompleteKind.TEAM,
            searchTerms = buildSearchTerms(
                team.nombre,
                team.traducirA,
                team.equipo,
                *team.ligaIds.toTypedArray(),
                *sports.toTypedArray()
            )
        )
    }

    fun fromLeagues(leagues: List<SportsLeagueRecord>): List<SportsAutocompleteItem> =
        leagues.map { league ->
            val sports = league.deporte.filter { it.isNotBlank() }
            SportsAutocompleteItem(
                id = league.id,
                label = formatLabel(league.nombre, sports),
                displayName = league.nombre,
                sports = sports,
                tournament = league.traducirA.ifBlank { league.ligaIds.firstOrNull().orEmpty() },
                teamOrPlayer = league.equipo,
                imageUrl = league.imagen,
                kind = SportsAutocompleteKind.LEAGUE,
                searchTerms = buildSearchTerms(
                    league.nombre,
                    league.traducirA,
                    league.equipo,
                    *league.ligaIds.toTypedArray()
                )
            )
        }

    private fun formatLabel(name: String, sports: List<String>): String {
        if (sports.isEmpty()) return name
        return "$name, ${sports.joinToString(", ") { SportsNames.sport(it) }}"
    }

    private fun buildSearchTerms(
        vararg values: String
    ): List<String> = values.flatMap { value ->
        value.split(",").map { it.trim() }
    }.filter { it.isNotBlank() }
}
