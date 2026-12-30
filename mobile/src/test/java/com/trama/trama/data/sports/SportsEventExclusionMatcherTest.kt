package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsExclusionsConfig
import com.trama.trama.data.model.sports.SportsFeaturedRule
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SportsEventExclusionMatcherTest {

    @Before
    fun setUp() {
        SportsExclusionProvider.update(SportsExclusionsConfig.defaults())
    }

    @After
    fun tearDown() {
        SportsExclusionProvider.update(SportsExclusionsConfig.defaults())
    }

    @Test
    fun shouldExcludeEvent_inferiorSuffix_excludesTeamB() {
        assertTrue(
            SportsEventExclusionMatcher.shouldExcludeEvent(
                liga = "Segunda RFEF",
                evento = "Real Madrid B - Castilla",
                excludeYouth = true,
                excludeFemale = false
            )
        )
    }

    @Test
    fun shouldExcludeEvent_wordEndingInSuffixLetter_isNotAReserveTeam() {
        assertFalse(
            SportsEventExclusionMatcher.shouldExcludeEvent(
                liga = "Primera",
                evento = "Sevilla - Betic",
                excludeYouth = true,
                excludeFemale = true
            )
        )
    }

    @Test
    fun shouldExcludeEvent_femaleSuffix_excludesTeamF() {
        assertTrue(
            SportsEventExclusionMatcher.shouldExcludeEvent(
                liga = "Liga F",
                evento = "Barcelona F - Levante",
                excludeYouth = false,
                excludeFemale = true
            )
        )
    }

    @Test
    fun shouldExcludeForRule_skipsInferiorExclusionWhenRuleTargetsBTeam() {
        val rule = featuredRule(
            torneo = "",
            evento = "Real Madrid B",
            excluirJuveniles = true,
            terminaConInferior = true
        )

        assertFalse(
            SportsEventExclusionMatcher.shouldExcludeForRule(
                liga = "Segunda RFEF",
                evento = "Real Madrid B - Castilla",
                rule = rule
            )
        )
    }

    @Test
    fun shouldExcludeForRule_appliesInferiorExclusionWhenRuleTargetsFirstTeam() {
        val rule = featuredRule(
            torneo = "",
            evento = "Real Madrid",
            excluirJuveniles = true,
            terminaConInferior = false
        )

        assertTrue(
            SportsEventExclusionMatcher.shouldExcludeForRule(
                liga = "Segunda RFEF",
                evento = "Real Madrid B - Castilla",
                rule = rule
            )
        )
    }

    private fun featuredRule(
        torneo: String,
        evento: String,
        excluirJuveniles: Boolean,
        terminaConInferior: Boolean,
        excluirFemeninos: Boolean = false
    ): SportsFeaturedRule = SportsFeaturedRule(
        id = "test",
        deporte = "Fútbol español",
        torneo = torneo,
        evento = evento,
        excluirJuveniles = excluirJuveniles,
        excluirFemeninos = excluirFemeninos,
        terminaConInferior = terminaConInferior,
        sortOrder = 1
    )
}
