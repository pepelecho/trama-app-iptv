package com.trama.trama.data.model.sports

import com.trama.trama.data.sports.SportsExclusionConstants

data class SportsEventRecord(
    val id: Int,
    val evento: String,
    val liga: String,
    val deporte: String,
    val canal: String,
    val fechaInicio: String,
    val fechaFin: String,
    val timezone: String,
    val idTopic: String? = null,
    /** "M", "F" o vacío si la competición no lo dice. */
    val genero: String = "",
    /** El nombre en el idioma de la app; vacío si es español o no hay traducción. */
    val eventoLocal: String = ""
)

data class SportsLeagueRecord(
    val id: String,
    val nombre: String,
    val imagen: String?,
    val equipo: String,
    val deporte: List<String>,
    val ligaIds: List<String>,
    val traducirA: String
)

data class SportsTeamRecord(
    val storageId: String,
    val id: String,
    val nombre: String,
    val imagen: String?,
    val equipo: String,
    val deporte: List<String>,
    val ligaIds: List<String>,
    val traducirA: String
)

data class SportsFeaturedRule(
    val id: String,
    val deporte: String,
    val torneo: String,
    val evento: String,
    val excluirJuveniles: Boolean,
    val excluirFemeninos: Boolean,
    val terminaConInferior: Boolean,
    val sortOrder: Int
)

data class SportsExclusionsConfig(
    val excluirInferiores: List<String>,
    val excluirFemeninos: List<String>,
    val palabraFinalFemenino: String,
    val palabrasFinalesInferiores: List<String>
) {
    companion object {
        fun defaults(): SportsExclusionsConfig = SportsExclusionsConfig(
            excluirInferiores = SportsExclusionConstants.excluirInferioresKeywords,
            excluirFemeninos = SportsExclusionConstants.excluirFemeninosKeywords,
            palabraFinalFemenino = SportsExclusionConstants.PALABRA_FINAL_FEMENINO,
            palabrasFinalesInferiores = SportsExclusionConstants.palabrasFinalesInferiores
        )
    }
}

data class SportsCatalogItem(
    val name: String,
    val logo: String?
)

enum class SportsContentSection {
    LIVE,
    SLIDER,
    FEATURED,
    TOURNAMENT_CARDS,
    SPORT_CARDS,
    TODAY,
    TOMORROW,
    MORE;

    companion object {
        val ALL: Set<SportsContentSection> = entries.toSet()
    }
}

data class SportsUiState(
    val isLoading: Boolean = true,
    val isEnabled: Boolean = true,
    val countryUnavailable: Boolean = false,
    /** El país tiene Deportes pero ahora no hay ningún evento que se emita en él. */
    val noEvents: Boolean = false,
    val errorMessage: String? = null,
    val cacheKey: Long = 0L,
    val configRevision: Long = 0L,
    val loadedSections: Set<SportsContentSection> = emptySet(),
    val isLoadingMore: Boolean = false,
    val channelSliderItems: List<com.trama.trama.ui.home.model.HomeSliderItem> = emptyList(),
    val liveEvents: List<com.trama.trama.ui.content.model.SportsEvent> = emptyList(),
    val featuredEvents: List<com.trama.trama.ui.content.model.SportsEvent> = emptyList(),
    val todayEvents: List<com.trama.trama.ui.content.model.SportsEvent> = emptyList(),
    val tomorrowEvents: List<com.trama.trama.ui.content.model.SportsEvent> = emptyList(),
    val moreEvents: List<com.trama.trama.ui.content.model.SportsEvent> = emptyList(),
    val tournamentCards: List<com.trama.trama.ui.content.model.SportsCardItem> = emptyList(),
    val sportCards: List<com.trama.trama.ui.content.model.SportsCardItem> = emptyList()
) {
    fun hasSection(section: SportsContentSection): Boolean = section in loadedSections

    fun isFullyLoaded(): Boolean = loadedSections.containsAll(SportsContentSection.ALL)
}

enum class SportsListFilter {
    LIVE,
    FEATURED,
    TODAY,
    FROM_TODAY,
    TOMORROW,
    MORE,
    SPORT,
    TOURNAMENT
}
