package com.trama.trama.ui.content.model

/**
 * Única fuente de "qué programa toca ahora/antes/después" a partir de una lista de [TvProgram] —
 * reutilizada por el slider de Inicio (móvil y TV), el apartado TV, la guía EPG y el reproductor
 * ([com.trama.trama.ui.player.PlayerChannelProgramSchedule], que delega aquí sus búsquedas puras)
 * para que las cuatro pantallas coincidan siempre en el mismo resultado.
 */
object TvProgramSchedule {

    fun programAt(programs: List<TvProgram>, timeMs: Long): TvProgram? =
        programs.firstOrNull { it.startTime <= timeMs && it.endTime > timeMs }

    fun nextProgramAfter(programs: List<TvProgram>, timeMs: Long): TvProgram? {
        val sorted = programs.sortedBy { it.startTime }
        val current = programAt(sorted, timeMs)
        if (current != null) {
            sorted.firstOrNull { it.startTime >= current.endTime }?.let { return it }
        }
        return sorted.firstOrNull { it.startTime > timeMs }
    }

    fun previousProgramBefore(programs: List<TvProgram>, timeMs: Long): TvProgram? {
        val sorted = programs.sortedBy { it.startTime }
        val current = programAt(sorted, timeMs)
        if (current != null) {
            return sorted.lastOrNull { it.endTime <= current.startTime }
        }
        return sorted.lastOrNull { it.endTime <= timeMs }
    }

    fun nextCatchupProgramAfter(
        programs: List<TvProgram>,
        timeMs: Long,
        archiveStartMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): TvProgram? = nextProgramAfter(programs, timeMs)?.takeIf {
        isProgramCatchupAvailable(it, archiveStartMs, nowMs)
    }

    fun previousCatchupProgramBefore(
        programs: List<TvProgram>,
        timeMs: Long,
        archiveStartMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): TvProgram? = previousProgramBefore(programs, timeMs)?.takeIf {
        isProgramCatchupAvailable(it, archiveStartMs, nowMs)
    }

    fun isProgramCatchupAvailable(
        program: TvProgram,
        archiveStartMs: Long,
        nowMs: Long
    ): Boolean {
        if (program.startTime <= 0L || program.endTime <= program.startTime) return false
        if (program.startTime >= nowMs) return false
        if (archiveStartMs > 0L && program.startTime < archiveStartMs) return false
        return true
    }

    fun isCurrentlyAiring(program: TvProgram, nowMs: Long = System.currentTimeMillis()): Boolean =
        program.startTime <= nowMs && program.endTime > nowMs
}
