package com.trama.trama.data.repository

import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.analysis.M3ULoader
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.playlists.PlaylistAnalysisException
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.remote.xtream.XtreamApiClient
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class PlaylistRefreshJobStore(
    private val refreshService: PlaylistRefreshService,
    private val playlistRepository: PlaylistRepository,
    private val catalogInvalidator: PlaylistCatalogInvalidator,
    private val applicationScope: CoroutineScope
) {

    data class JobState(
        val progress: Int = 0,
        val message: String = "",
        val phase: Phase = Phase.IDLE,
        val errorMessage: String? = null
    ) {
        val isRunning: Boolean get() = phase == Phase.RUNNING
    }

    enum class Phase {
        IDLE,
        RUNNING,
        SUCCESS,
        ERROR
    }

    private val jobs = ConcurrentHashMap<Long, MutableStateFlow<JobState>>()
    private val runningJobs = ConcurrentHashMap<Long, Job>()

    fun observe(playlistId: Long): StateFlow<JobState> {
        return jobs.getOrPut(playlistId) { MutableStateFlow(JobState()) }.asStateFlow()
    }

    fun startRefresh(playlist: PlaylistEntity, stored: StoredCategorySelection) {
        if (!playlist.enabled) return

        val stateFlow = jobs.getOrPut(playlist.id) { MutableStateFlow(JobState()) }
        if (stateFlow.value.phase == Phase.RUNNING) return

        val job = applicationScope.launch {
            val latest = playlistRepository.getPlaylistById(playlist.id)
            if (latest == null || !latest.enabled) {
                stateFlow.value = JobState()
                return@launch
            }

            stateFlow.value = JobState(progress = 0, message = "", phase = Phase.RUNNING)
            val playlistStartedAt = CatalogDebugLog.now()
            CatalogDebugLog.catalog("PLAYLIST START id=${playlist.id} name='${latest.name}' type=${latest.type} lastUpdate=${latest.lastUpdate}")
            refreshService.refresh(
                latest,
                stored,
                // Primera importación: cada tipo de contenido se enseña en cuanto llega.
                onPartialContent = {
                    CatalogDebugLog.catalog("PLAYLIST id=${playlist.id} partial content published -> invalidateForPartialImport")
                    catalogInvalidator.invalidateForPartialImport()
                }
            ) { progress, message ->
                stateFlow.value = JobState(
                    progress = progress,
                    message = message,
                    phase = Phase.RUNNING
                )
            }.onSuccess {
                // Solo se invalida esta playlist (estructura + EPG propio); las demás siguen
                // su propio ciclo periódico de refresco EPG sin necesidad de reforzarlo aquí.
                CatalogDebugLog.catalog(
                    "PLAYLIST END id=${playlist.id} success totalMs=${CatalogDebugLog.elapsedMs(playlistStartedAt)} -> invalidateForPlaylistRefresh"
                )
                catalogInvalidator.invalidateForPlaylistRefresh(playlist.id)
                stateFlow.value = JobState(progress = 100, message = "", phase = Phase.SUCCESS)
            }.onFailure { error ->
                CatalogDebugLog.catalog(
                    "PLAYLIST END id=${playlist.id} FAILED totalMs=${CatalogDebugLog.elapsedMs(playlistStartedAt)} error=${error.javaClass.simpleName}"
                )
                TramaLog.w(TAG, "Error al actualizar playlist ${playlist.id}", error)
                stateFlow.value = JobState(
                    progress = 0,
                    message = "",
                    phase = Phase.ERROR,
                    errorMessage = describeError(error)
                )
            }
        }
        runningJobs[playlist.id] = job
        job.invokeOnCompletion { runningJobs.remove(playlist.id) }
    }

    suspend fun startRefreshAndAwait(
        playlist: PlaylistEntity,
        stored: StoredCategorySelection
    ): Boolean {
        if (!playlist.enabled) return true

        val stateFlow = jobs.getOrPut(playlist.id) { MutableStateFlow(JobState()) }
        if (stateFlow.value.phase != Phase.RUNNING) {
            startRefresh(playlist, stored)
        }

        val job = runningJobs[playlist.id] ?: return stateFlow.value.phase != Phase.ERROR
        job.join()
        return stateFlow.value.phase != Phase.ERROR
    }

    fun cancelRefresh(playlistId: Long) {
        runningJobs.remove(playlistId)?.cancel()
        jobs[playlistId]?.value = JobState()
    }

    fun resetPhase(playlistId: Long) {
        jobs[playlistId]?.update { current ->
            if (current.phase == Phase.RUNNING) current else JobState()
        }
    }

    /**
     * Centraliza aquí la clasificación de errores (antes vivía solo en el asistente, que ahora ya
     * no ejecuta el análisis en primer plano): cualquier consumidor del job (asistente, editor,
     * refresco periódico) obtiene el mismo mensaje legible.
     */
    private fun describeError(error: Throwable): String = when (error) {
        is XtreamApiClient.XtreamAuthException -> error.message ?: "Credenciales incorrectas"
        is XtreamApiClient.XtreamConnectionException -> error.message ?: "Error de conexión con el servidor"
        is M3ULoader.M3ULoadException -> error.message ?: "No se pudo cargar la lista M3U"
        is PlaylistAnalysisException -> error.message ?: "No se pudo analizar la playlist"
        else -> "No se pudo analizar la playlist"
    }

    companion object {
        private const val TAG = "PlaylistRefreshJobStore"
    }
}
