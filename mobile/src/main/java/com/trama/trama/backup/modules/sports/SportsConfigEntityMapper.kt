package com.trama.trama.backup.modules.sports

import com.trama.trama.data.local.entities.SportsCacheMetaEntity
import com.trama.trama.data.local.entities.SportsFeaturedRuleEntity
import com.trama.trama.data.local.entities.SportsFilterSportEntity
import com.trama.trama.data.local.entities.SportsSportPriorityEntity

fun SportsSportPriorityEntity.toDto() = SportsPriorityDto(sportName, sortOrder)
fun SportsPriorityDto.toEntity() = SportsSportPriorityEntity(sportName, sortOrder)

fun SportsFilterSportEntity.toDto() = SportsFilterDto(sportName, sortOrder)
fun SportsFilterDto.toEntity() = SportsFilterSportEntity(sportName, sortOrder)

fun SportsFeaturedRuleEntity.toDto() = SportsFeaturedRuleDto(
    id = id,
    deporte = deporte,
    torneo = torneo,
    evento = evento,
    excluirJuveniles = excluirJuveniles,
    excluirFemeninos = excluirFemeninos,
    terminaConInferior = terminaConInferior,
    sortOrder = sortOrder
)

fun SportsFeaturedRuleDto.toEntity() = SportsFeaturedRuleEntity(
    id = id,
    deporte = deporte,
    torneo = torneo,
    evento = evento,
    excluirJuveniles = excluirJuveniles,
    excluirFemeninos = excluirFemeninos,
    terminaConInferior = terminaConInferior,
    sortOrder = sortOrder
)

fun SportsCacheMetaEntity.toConfigDto() = SportsCacheConfigDto(
    eventsEnabled = eventsEnabled,
    teamsEnabled = teamsEnabled,
    selectedChannelsJson = selectedChannelsJson,
    featuredAutoRemindersEnabled = featuredAutoRemindersEnabled
)

/** `eventsFetchedAt`/`teamsFetchedAt` se reinician a 0 para forzar un refresco tras restaurar. */
fun SportsCacheConfigDto.toEntity() = SportsCacheMetaEntity(
    id = SportsCacheMetaEntity.SINGLETON_ID,
    eventsFetchedAt = 0L,
    teamsFetchedAt = 0L,
    eventsEnabled = eventsEnabled,
    teamsEnabled = teamsEnabled,
    selectedChannelsJson = selectedChannelsJson,
    featuredAutoRemindersEnabled = featuredAutoRemindersEnabled
)
