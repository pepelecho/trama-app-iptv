package com.trama.trama.ui.components

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Avisos de sincronización que ve el usuario ("Actualizando lista…", "Lista actualizada",
 * "Actualizando guía EPG…", "Guía EPG actualizada"). Única fuente de lo que pinta
 * [SyncBannerView], en móvil y en TV.
 *
 * REGLA: aquí solo entra trabajo que el USUARIO ha provocado — pulsar «Actualizar lista» o
 * «Actualizar EPG», cargar una lista nueva, o abrir la app con una lista sin catálogo (backup
 * recién restaurado). Las actualizaciones automáticas en segundo plano (refresco periódico de
 * listas o de EPG, "actualizar al abrir" de una lista ya instalada, workers) NO deben llamar a
 * nada de esta clase: el usuario no debe enterarse de ellas. Por eso esto es una API explícita
 * (la llaman solo esos puntos concretos: `PlaylistUpdateCoordinator` y
 * `EpgManualRefreshJobStore`) y no un derivado de "hay un refresco en marcha".
 */
class SyncNoticeCenter(private val scope: CoroutineScope) {

    enum class Kind { LIST, EPG }

    /** [done] `false` = en curso (puntos animados); `true` = recién terminado bien (check verde). */
    data class Notice(val kind: Kind, val done: Boolean)

    private val _notices = MutableStateFlow<List<Notice>>(emptyList())

    /** En orden de pintado: primero la lista, debajo el EPG. Pueden estar los dos a la vez. */
    val notices: StateFlow<List<Notice>> = _notices.asStateFlow()

    private val running = IntArray(Kind.entries.size)
    private val doneVisible = BooleanArray(Kind.entries.size)
    private val doneExpiry = arrayOfNulls<Job>(Kind.entries.size)

    fun started(kind: Kind) = synchronized(this) {
        running[kind.ordinal]++
        // Una nueva actualización sustituye al "actualizada" de la anterior.
        doneExpiry[kind.ordinal]?.cancel()
        doneVisible[kind.ordinal] = false
        publish()
    }

    /** [success] `false`: el aviso en curso desaparece sin más (el error lo cuenta quien falló). */
    fun finished(kind: Kind, success: Boolean) = synchronized(this) {
        running[kind.ordinal] = (running[kind.ordinal] - 1).coerceAtLeast(0)
        if (running[kind.ordinal] == 0 && success) {
            doneVisible[kind.ordinal] = true
            doneExpiry[kind.ordinal]?.cancel()
            doneExpiry[kind.ordinal] = scope.launch(Dispatchers.Default) {
                delay(DONE_VISIBLE_MS)
                synchronized(this@SyncNoticeCenter) {
                    doneVisible[kind.ordinal] = false
                    publish()
                }
            }
        }
        publish()
    }

    private fun publish() {
        _notices.value = Kind.entries.mapNotNull { kind ->
            when {
                running[kind.ordinal] > 0 -> Notice(kind, done = false)
                doneVisible[kind.ordinal] -> Notice(kind, done = true)
                else -> null
            }
        }
    }

    companion object {
        /** Cuánto se queda a la vista el aviso de "… actualizada". */
        private const val DONE_VISIBLE_MS = 4_000L
    }
}
