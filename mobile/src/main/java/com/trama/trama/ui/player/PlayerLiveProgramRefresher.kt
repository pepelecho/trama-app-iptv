package com.trama.trama.ui.player

import com.trama.trama.ui.content.model.LiveProgramRefreshScheduler

/**
 * Vuelve a cargar la EPG del canal en directo cuando termina el programa actual. Envoltorio fino
 * sobre [LiveProgramRefreshScheduler] (fuente única, compartida con Inicio, TV y la guía) que
 * conserva el nombre y el margen mínimo históricos de este call site: aquí "actualizar" implica
 * volver a resolver la EPG contra Room, así que conviene no reintentarlo antes de 15s aunque el
 * fin de programa ya haya pasado.
 */
class PlayerLiveProgramRefresher(
    onRefresh: () -> Unit
) {
    private val scheduler = LiveProgramRefreshScheduler(onRefresh)

    fun schedule(programEndEpochMs: Long) {
        val boundary = if (programEndEpochMs > System.currentTimeMillis()) {
            programEndEpochMs
        } else {
            System.currentTimeMillis() + MIN_REFETCH_DELAY_MS
        }
        scheduler.schedule(boundary)
    }

    fun cancel() = scheduler.cancel()

    companion object {
        private const val MIN_REFETCH_DELAY_MS = 15_000L
    }
}
