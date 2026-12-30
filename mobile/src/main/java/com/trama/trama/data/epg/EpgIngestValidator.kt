package com.trama.trama.data.epg

/**
 * Lo que la ingesta sabe de un documento ya escrito en staging, antes de decidir si se
 * promueve. Se rellena en `EpgIngestPipeline` con contadores SQL sobre `epg_programmes_staging`
 * (el documento en memoria no existe), salvo [channels], que cuenta los `<channel>` recibidos.
 */
data class EpgIngestStats(
    val channels: Int,
    val programmes: Int,
    val channelsWithProgrammes: Int,
    val earliestStartMs: Long?,
    val latestEndMs: Long?,
    /** Programas que la fuente tenía en la tabla activa antes de esta ingesta. */
    val previousProgrammes: Int
)

/**
 * Valores de ajuste de la ingesta. Son configuración, no arquitectura: viven aquí para no
 * repartirse por el pipeline (la configuración de la guía en sí llegará en `GuideConfig`,
 * Etapa 2).
 */
data class EpgIngestConfig(
    /** Programas por lote de escritura a staging (y máximo de programas vivos en memoria). */
    val batchSize: Int = 500,
    /** Por debajo de esta fracción del recuento anterior se avisa de posible feed degradado... */
    val shrinkWarnRatio: Double = 0.2,
    /** ...pero solo si el recuento anterior era significativo. */
    val shrinkWarnMinPrevious: Int = 500,
    /**
     * Un refresco que esperó al mutex y encuentra que otro intento de la misma fuente se
     * completó DESPUÉS de su petición no repite la descarga (`AlreadyFresh`)... pero solo si esa
     * finalización está a menos de esta distancia de la petición. Acota el efecto de un reloj del
     * dispositivo puesto hacia atrás: sin este límite, cualquier `fetchedAt` "del futuro"
     * bloquearía todos los refrescos, también los manuales, hasta que la hora lo alcanzara.
     */
    val alreadyFreshWindowMs: Long = 30L * 60_000L
)

/**
 * Reestructuración de la guía, Etapa 1: validación PURA de una ingesta antes del swap atómico.
 * Los datos activos solo se sustituyen por un documento que demuestre ser un documento: nunca
 * por uno vacío, sin canales o con rango incoherente. Un documento anormalmente reducido se
 * acepta con aviso: el feed es autoritativo solo dentro de su cobertura por canal (ver
 * `EpgProgrammeStagingDao.deleteActiveCoveredByIngest`), así que lo que no cubre se conserva.
 */
object EpgIngestValidator {

    sealed class Verdict {
        data class Accept(val warnings: List<String> = emptyList()) : Verdict()
        data class Reject(val reason: String) : Verdict()
    }

    fun validate(stats: EpgIngestStats, config: EpgIngestConfig = EpgIngestConfig()): Verdict {
        if (stats.channels <= 0) return Verdict.Reject("El XMLTV no declara ningún canal")
        if (stats.programmes <= 0) return Verdict.Reject("El XMLTV no contiene ningún programa")
        if (stats.channelsWithProgrammes <= 0) return Verdict.Reject("Ningún canal tiene programas")
        val earliest = stats.earliestStartMs ?: return Verdict.Reject("Sin rango temporal (inicio)")
        val latest = stats.latestEndMs ?: return Verdict.Reject("Sin rango temporal (fin)")
        if (latest <= earliest) return Verdict.Reject("Rango temporal incoherente ($earliest >= $latest)")

        val warnings = mutableListOf<String>()
        if (stats.previousProgrammes >= config.shrinkWarnMinPrevious &&
            stats.programmes < stats.previousProgrammes * config.shrinkWarnRatio
        ) {
            warnings += "Documento mucho más pequeño que el anterior " +
                "(${stats.programmes} frente a ${stats.previousProgrammes} programas)"
        }
        return Verdict.Accept(warnings)
    }
}
