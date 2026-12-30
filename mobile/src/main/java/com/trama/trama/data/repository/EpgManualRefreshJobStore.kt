package com.trama.trama.data.repository

import com.trama.trama.core.util.TramaLog
import com.trama.trama.ui.components.SyncNoticeCenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * «Actualizar EPG ahora» (editor de listas, móvil y TV) fuera del ciclo de vida de la pantalla.
 *
 * Antes cada pantalla llamaba a [TvEpgService.refreshAllSources] dentro de su
 * `viewLifecycleOwner.lifecycleScope`: salir del editor o de Opciones cancelaba la corrutina y,
 * con ella, la descarga e ingesta del EPG a medias. Aquí el trabajo corre en el ámbito de la
 * aplicación (igual que el refresco de la lista en [PlaylistRefreshJobStore]) y la pantalla solo
 * observa: si se cierra, la actualización sigue hasta terminar; si se vuelve a abrir mientras
 * tanto, recupera el porcentaje en curso.
 *
 * Es además el ÚNICO origen del aviso visible "Actualizando guía EPG…" / "Guía EPG actualizada"
 * ([SyncNoticeCenter]): por aquí solo pasa la actualización que pide el usuario con el botón. Las
 * automáticas (`EpgUpdateCoordinator`, periódicas o al abrir la app) no pasan por esta clase a
 * propósito — el usuario no debe enterarse de ellas.
 */
class EpgManualRefreshJobStore(
    private val applicationScope: CoroutineScope,
    private val tvEpgService: TvEpgService,
    private val syncNotices: SyncNoticeCenter? = null
) {

    enum class Phase { IDLE, RUNNING, FINISHED }

    /** [result] `null` en [Phase.FINISHED] = falló con una excepción. */
    data class JobState(
        val phase: Phase = Phase.IDLE,
        val percent: Int = 0,
        val result: TvEpgService.EpgRefreshResult? = null
    )

    private val jobs = ConcurrentHashMap<Long, MutableStateFlow<JobState>>()

    fun observe(playlistId: Long): StateFlow<JobState> = stateFor(playlistId).asStateFlow()

    /** No hace nada si ya hay una actualización en marcha para esa lista. */
    fun start(playlistId: Long, userAgent: String?) {
        val state = stateFor(playlistId)
        if (state.value.phase == Phase.RUNNING) return
        state.value = JobState(phase = Phase.RUNNING)
        syncNotices?.started(SyncNoticeCenter.Kind.EPG)
        applicationScope.launch(Dispatchers.IO) {
            val result = runCatching {
                tvEpgService.refreshAllSources(playlistId, userAgent) { completed, total ->
                    val percent = (completed * 100 / total.coerceAtLeast(1)).coerceIn(0, 100)
                    state.value = JobState(phase = Phase.RUNNING, percent = percent)
                }
            }.onFailure { TramaLog.w(TAG, "Error al actualizar el EPG de la playlist $playlistId", it) }
            state.value = JobState(phase = Phase.FINISHED, percent = 100, result = result.getOrNull())
            syncNotices?.finished(
                SyncNoticeCenter.Kind.EPG,
                success = result.getOrNull()?.isFullSuccess == true
            )
        }
    }

    /** La pantalla ya ha enseñado el resultado: vuelve a reposo para no repetirlo al reabrirla. */
    fun acknowledge(playlistId: Long) {
        val state = stateFor(playlistId)
        if (state.value.phase == Phase.FINISHED) state.value = JobState()
    }

    private fun stateFor(playlistId: Long) = jobs.getOrPut(playlistId) { MutableStateFlow(JobState()) }

    companion object {
        private const val TAG = "EpgManualRefresh"
    }
}
