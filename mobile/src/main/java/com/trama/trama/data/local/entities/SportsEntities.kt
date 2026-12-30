package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.trama.trama.data.model.sports.SportsEventRecord
import com.trama.trama.data.model.sports.SportsFeaturedRule
import com.trama.trama.data.model.sports.SportsLeagueRecord
import com.trama.trama.data.model.sports.SportsTeamRecord

@Entity(tableName = "sports_events")
data class SportsEventEntity(
    @PrimaryKey
    val id: Int,
    val evento: String,
    val liga: String,
    val deporte: String,
    val canal: String,
    val fechaInicio: String,
    val fechaFin: String,
    val timezone: String,
    val idTopic: String?,
    val fetchedAt: Long,
    val genero: String = "",
    val eventoLocal: String = ""
) {
    fun toRecord(): SportsEventRecord = SportsEventRecord(
        id = id,
        evento = evento,
        liga = liga,
        deporte = deporte,
        canal = canal,
        fechaInicio = fechaInicio,
        fechaFin = fechaFin,
        timezone = timezone,
        idTopic = idTopic,
        genero = genero,
        eventoLocal = eventoLocal
    )

    companion object {
        fun fromRecord(record: SportsEventRecord, fetchedAt: Long): SportsEventEntity =
            SportsEventEntity(
                id = record.id,
                evento = record.evento,
                liga = record.liga,
                deporte = record.deporte,
                canal = record.canal,
                fechaInicio = record.fechaInicio,
                fechaFin = record.fechaFin,
                timezone = record.timezone,
                idTopic = record.idTopic,
                fetchedAt = fetchedAt,
                genero = record.genero,
                eventoLocal = record.eventoLocal
            )
    }
}

@Entity(
    tableName = "sports_leagues",
    indices = [Index(value = ["nombre"])]
)
data class SportsLeagueEntity(
    @PrimaryKey
    val id: String,
    val nombre: String,
    val imagen: String?,
    val equipo: String,
    val deporteJson: String,
    val ligaIdsJson: String,
    val traducirA: String,
    val fetchedAt: Long
) {
    fun toRecord(): SportsLeagueRecord = SportsLeagueRecord(
        id = id,
        nombre = nombre,
        imagen = imagen,
        equipo = equipo,
        deporte = SportsJsonLists.decode(deporteJson),
        ligaIds = SportsJsonLists.decode(ligaIdsJson),
        traducirA = traducirA
    )
}

@Entity(
    tableName = "sports_teams",
    indices = [Index(value = ["nombre"]), Index(value = ["apiId"])]
)
data class SportsTeamEntity(
    @PrimaryKey
    val storageId: String,
    val apiId: String,
    val nombre: String,
    val imagen: String?,
    val equipo: String,
    val deporteJson: String,
    val ligaIdsJson: String,
    val traducirA: String,
    val fetchedAt: Long
) {
    fun toRecord(): SportsTeamRecord = SportsTeamRecord(
        storageId = storageId,
        id = apiId,
        nombre = nombre,
        imagen = imagen,
        equipo = equipo,
        deporte = SportsJsonLists.decode(deporteJson),
        ligaIds = SportsJsonLists.decode(ligaIdsJson),
        traducirA = traducirA
    )
}

@Entity(tableName = "sports_sport_priorities")
data class SportsSportPriorityEntity(
    @PrimaryKey
    val sportName: String,
    val sortOrder: Int
)

@Entity(tableName = "sports_filter_sports")
data class SportsFilterSportEntity(
    @PrimaryKey
    val sportName: String,
    val sortOrder: Int
)

@Entity(tableName = "sports_featured_rules")
data class SportsFeaturedRuleEntity(
    @PrimaryKey
    val id: String,
    val deporte: String,
    val torneo: String,
    val evento: String,
    val excluirJuveniles: Boolean,
    val excluirFemeninos: Boolean,
    val terminaConInferior: Boolean,
    val sortOrder: Int
) {
    fun toRule(): SportsFeaturedRule = SportsFeaturedRule(
        id = id,
        deporte = deporte,
        torneo = torneo,
        evento = evento,
        excluirJuveniles = excluirJuveniles,
        excluirFemeninos = excluirFemeninos,
        terminaConInferior = terminaConInferior,
        sortOrder = sortOrder
    )

    companion object {
        fun fromRule(rule: SportsFeaturedRule): SportsFeaturedRuleEntity = SportsFeaturedRuleEntity(
            id = rule.id,
            deporte = rule.deporte,
            torneo = rule.torneo,
            evento = rule.evento,
            excluirJuveniles = rule.excluirJuveniles,
            excluirFemeninos = rule.excluirFemeninos,
            terminaConInferior = rule.terminaConInferior,
            sortOrder = rule.sortOrder
        )
    }
}

@Entity(tableName = "sports_cache_meta")
data class SportsCacheMetaEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    val eventsFetchedAt: Long = 0L,
    val teamsFetchedAt: Long = 0L,
    val eventsEnabled: Boolean = true,
    val teamsEnabled: Boolean = true,
    val selectedChannelsJson: String = "",
    val featuredAutoRemindersEnabled: Boolean = true,
    /** Huella de all.json ya guardado (y zona horaria): si no cambia, no se vuelve a bajar. */
    val eventsHash: String = ""
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

object SportsJsonLists {
    fun encode(values: List<String>): String = values.joinToString("\u001F")

    fun decode(raw: String): List<String> =
        raw.split('\u001F').filter { it.isNotBlank() }
}
