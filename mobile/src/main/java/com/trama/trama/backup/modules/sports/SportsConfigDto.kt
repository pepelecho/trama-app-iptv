package com.trama.trama.backup.modules.sports

/**
 * Solo configuración de usuario del apartado Deportes. Deliberadamente NO incluye
 * `SportsEventEntity`/`SportsLeagueEntity`/`SportsTeamEntity`: son caché descargada de la API,
 * se re-sincronizan solas y respaldarlos solo arriesgaría a restaurar datos obsoletos.
 */
data class SportsConfigDto(
    val priorities: List<SportsPriorityDto>,
    val filters: List<SportsFilterDto>,
    val featuredRules: List<SportsFeaturedRuleDto>,
    val cacheConfig: SportsCacheConfigDto
)

data class SportsPriorityDto(val sportName: String, val sortOrder: Int)

data class SportsFilterDto(val sportName: String, val sortOrder: Int)

data class SportsFeaturedRuleDto(
    val id: String,
    val deporte: String,
    val torneo: String,
    val evento: String,
    val excluirJuveniles: Boolean,
    val excluirFemeninos: Boolean,
    val terminaConInferior: Boolean,
    val sortOrder: Int
)

/**
 * Subconjunto de [com.trama.trama.data.local.entities.SportsCacheMetaEntity] que sí es
 * configuración de usuario. `eventsFetchedAt`/`teamsFetchedAt` se excluyen a propósito: son
 * marcas de tiempo de caché, se reinician a 0 al restaurar para forzar un refresco.
 */
data class SportsCacheConfigDto(
    val eventsEnabled: Boolean,
    val teamsEnabled: Boolean,
    val selectedChannelsJson: String,
    val featuredAutoRemindersEnabled: Boolean
)
