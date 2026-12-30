package com.trama.trama.ui.androidtv.epg.navigation

import com.trama.trama.ui.androidtv.epg.model.EpgGuideData

/**
 * Guía EPG canvas, Fase 3: qué pasa con la selección `(fila, instante)` cuando cambian los datos.
 *
 * Política explícita y determinista:
 *  1. El INSTANTE nunca cambia por una actualización de datos (solo se acota a la cobertura nueva).
 *  2. La fila se identifica por el CANAL (id estable de Trama), no por el índice: si el canal que
 *     estaba en la fila N sigue existiendo, se selecciona su fila nueva (normalmente la misma N,
 *     porque dentro de una sesión las filas son append-only).
 *  3. Si el canal ya no existe (sesión nueva con otra categoría/catálogo): se conserva el índice
 *     anterior acotado a las filas disponibles. No se busca "el programa más parecido" ni el
 *     primero de ninguna fila: el instante es el mismo y el programa se vuelve a derivar.
 *  4. Sin filas: fila 0 (la selección sigue existiendo, sin programa).
 */
object EpgSelectionPolicy {

    fun remap(selection: EpgSelection, previous: EpgGuideData, next: EpgGuideData): EpgSelection {
        if (next.rowCount == 0) return selection.copy(rowIndex = 0)
        val previousId = if (selection.rowIndex in 0 until previous.rowCount) previous.channelAt(selection.rowIndex).id else null
        val sameIndexId = if (selection.rowIndex in 0 until next.rowCount) next.channelAt(selection.rowIndex).id else null
        val rowIndex = when {
            previousId == null -> selection.rowIndex.coerceIn(0, next.rowCount - 1)
            sameIndexId == previousId -> selection.rowIndex
            else -> {
                val found = (0 until next.rowCount).firstOrNull { next.channelAt(it).id == previousId }
                found ?: selection.rowIndex.coerceIn(0, next.rowCount - 1)
            }
        }
        return selection.copy(rowIndex = rowIndex)
    }
}
