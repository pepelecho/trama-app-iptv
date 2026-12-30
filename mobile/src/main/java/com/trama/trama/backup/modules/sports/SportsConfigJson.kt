package com.trama.trama.backup.modules.sports

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "sports"

object SportsConfigJson {

    fun serialize(dto: SportsConfigDto): JSONObject =
        JSONObject().apply {
            put("priorities", JSONArray().apply {
                dto.priorities.forEach { put(JSONObject().apply { put("sportName", it.sportName); put("sortOrder", it.sortOrder) }) }
            })
            put("filters", JSONArray().apply {
                dto.filters.forEach { put(JSONObject().apply { put("sportName", it.sportName); put("sortOrder", it.sortOrder) }) }
            })
            put("featuredRules", JSONArray().apply {
                dto.featuredRules.forEach {
                    put(
                        JSONObject().apply {
                            put("id", it.id)
                            put("deporte", it.deporte)
                            put("torneo", it.torneo)
                            put("evento", it.evento)
                            put("excluirJuveniles", it.excluirJuveniles)
                            put("excluirFemeninos", it.excluirFemeninos)
                            put("terminaConInferior", it.terminaConInferior)
                            put("sortOrder", it.sortOrder)
                        }
                    )
                }
            })
            put("cacheConfig", JSONObject().apply {
                put("eventsEnabled", dto.cacheConfig.eventsEnabled)
                put("teamsEnabled", dto.cacheConfig.teamsEnabled)
                put("selectedChannelsJson", dto.cacheConfig.selectedChannelsJson)
                put("featuredAutoRemindersEnabled", dto.cacheConfig.featuredAutoRemindersEnabled)
            })
        }

    fun deserialize(json: JSONObject): ValidationResult<SportsConfigDto> {
        return try {
            val priorities = json.getJSONArray("priorities").let { array ->
                (0 until array.length()).map { i ->
                    val obj = array.getJSONObject(i)
                    SportsPriorityDto(obj.getString("sportName"), obj.getInt("sortOrder"))
                }
            }
            val filters = json.getJSONArray("filters").let { array ->
                (0 until array.length()).map { i ->
                    val obj = array.getJSONObject(i)
                    SportsFilterDto(obj.getString("sportName"), obj.getInt("sortOrder"))
                }
            }
            val featuredRules = json.getJSONArray("featuredRules").let { array ->
                (0 until array.length()).map { i ->
                    val obj = array.getJSONObject(i)
                    SportsFeaturedRuleDto(
                        id = obj.getString("id"),
                        deporte = obj.getString("deporte"),
                        torneo = obj.getString("torneo"),
                        evento = obj.getString("evento"),
                        excluirJuveniles = obj.getBoolean("excluirJuveniles"),
                        excluirFemeninos = obj.getBoolean("excluirFemeninos"),
                        terminaConInferior = obj.getBoolean("terminaConInferior"),
                        sortOrder = obj.getInt("sortOrder")
                    )
                }
            }
            val cacheConfigJson = json.getJSONObject("cacheConfig")
            val cacheConfig = SportsCacheConfigDto(
                eventsEnabled = cacheConfigJson.getBoolean("eventsEnabled"),
                teamsEnabled = cacheConfigJson.getBoolean("teamsEnabled"),
                selectedChannelsJson = cacheConfigJson.getString("selectedChannelsJson"),
                featuredAutoRemindersEnabled = cacheConfigJson.getBoolean("featuredAutoRemindersEnabled")
            )
            ValidationResult.Valid(SportsConfigDto(priorities, filters, featuredRules, cacheConfig))
        } catch (e: JSONException) {
            ValidationResult.Invalid(
                listOf(ValidationError(MODULE_ID, "sports", "Malformed sports config: ${e.message}"))
            )
        }
    }
}
