package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsExclusionsConfig

object SportsExclusionProvider {

    @Volatile
    private var config: SportsExclusionsConfig = SportsExclusionsConfig.defaults()

    val excluirInferioresKeywords: List<String>
        get() = config.excluirInferiores

    val excluirFemeninosKeywords: List<String>
        get() = config.excluirFemeninos

    val palabraFinalFemenino: String
        get() = config.palabraFinalFemenino

    val palabrasFinalesInferiores: List<String>
        get() = config.palabrasFinalesInferiores

    fun update(newConfig: SportsExclusionsConfig) {
        config = newConfig
    }

    fun current(): SportsExclusionsConfig = config
}
