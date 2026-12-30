package com.trama.trama.data.repository

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.model.tv.TvGuideConstants
import kotlinx.coroutines.CancellationException

/**
 * Trama (H1, auditoría de escalado de la guía TV a catálogos grandes): cursor opaco de
 * paginación de "Todos los canales". [TvViewModel][com.trama.trama.ui.fragments.TvViewModel]
 * solo debe recibirlo de una página ([TvGuideRepository.ChannelsPage.nextCursor]) y reenviarlo
 * tal cual en la siguiente llamada -- no debe leer ni construir sus campos, son de solo lectura
 * para [pageAllChannels].
 */
data class TvGuideChannelCursor internal constructor(
    internal val playlistIndex: Int,
    internal val categoryIndex: Int,
    internal val afterListOrder: Int,
    internal val afterRowId: Long,
    internal val seenKeys: Set<String>
) {
    companion object {
        internal val START = TvGuideChannelCursor(0, 0, Int.MIN_VALUE, Long.MIN_VALUE, emptySet())
    }
}

/** Una playlist ya resuelta a su lista ORDENADA de categorías seleccionadas (con sus claves de
 *  filtro ya calculadas) -- lo mismo que [TvGuideRepository] ya calculaba para construir la
 *  estructura de categorías, aquí empaquetado para poder recorrerlo de forma reanudable. */
internal data class TvGuidePlaylistPlan(
    val playlistId: Long,
    val playlistName: String,
    val categories: List<TvGuideCategoryPlan>
)

internal data class TvGuideCategoryPlan(val filterIds: List<String>)

/** Una fila de canal ya mapeada a [AnalyzedItem], junto con la clave de continuación
 *  (`listOrder`/`rowId`) que hace falta para construir el siguiente cursor -- así
 *  [pageAllChannels] no depende de ningún tipo de Room y se puede probar con datos en memoria. */
internal data class TvGuideChannelRow(val item: AnalyzedItem, val listOrder: Int, val rowId: Long)

/** Pide un lote (nunca un recorrido completo) de canales de UNA categoría de UNA playlist,
 *  continuando después de (`afterListOrder`, `afterRowId`) -- equivalente en forma a
 *  `ChannelDao.getByCategoriesIgnoreCaseAfter`, pero como interfaz para poder sustituirlo por
 *  datos en memoria en tests. */
internal fun interface TvGuideCategoryChannelFetcher {
    suspend fun fetch(
        playlistId: Long,
        categoryFilterIds: List<String>,
        afterListOrder: Int,
        afterRowId: Long,
        limit: Int
    ): List<TvGuideChannelRow>
}

/**
 * Trama (H1): recorrido REANUDABLE de "Todos los canales" -- playlists en orden, dentro de cada
 * una sus categorías seleccionadas en orden, dentro de cada categoría los canales por
 * `(listOrder, rowId)`, deduplicando por clave (un canal repetido en varias listas cuenta una
 * vez, gana la primera que lo trae -- mismo criterio que el recorrido en memoria que sustituye
 * para esta ruta, `TvGuideRepository.streamHomeChannelEntries`).
 *
 * A diferencia de ese recorrido, esta función es PURA respecto a Room: recibe el plan de
 * playlists/categorías YA resuelto y una función [fetch] para pedir un lote -- no conoce
 * `ChannelDao` ni `PlaylistRepository`, así que es enteramente testeable con datos en memoria,
 * sin montar ninguna base de datos real. `TvGuideRepository.loadAllChannelsPage()` es la única
 * llamadora real, con un [fetch] que sí llama a `ChannelDao.getByCategoriesIgnoreCaseAfter()`.
 *
 * Coste por llamada: como máximo, una consulta [fetch] por cada categoría que se agota dentro de
 * esta página (normalmente una sola, la que aporta las [limit] filas) más, como mucho, una
 * consulta adicional para confirmar que la categoría actual seguía teniendo más -- nunca vuelve
 * a pedir categorías/playlists ya completamente consumidas en llamadas anteriores, que es
 * exactamente el coste O(n²) que tenía `streamHomeChannelEntries` (recorría desde el principio en
 * cada página).
 *
 * `cursor` avanza estrictamente hacia delante (nunca retrocede playlist/categoría/posición)
 * dentro de una sola llamada, así que esta función siempre termina: o se llena `limit`, o se
 * agotan todas las playlists/categorías del `plan` (cursor final `null`).
 */
internal suspend fun pageAllChannels(
    plan: List<TvGuidePlaylistPlan>,
    cursor: TvGuideChannelCursor,
    limit: Int,
    useCompositeKeys: Boolean,
    fetch: TvGuideCategoryChannelFetcher,
    onSkippedCategory: (suspend (playlistIndex: Int, error: Exception) -> Unit)? = null
): Pair<List<TvGuideChannelEntry>, TvGuideChannelCursor?> {
    if (limit <= 0) return emptyList<TvGuideChannelEntry>() to cursor

    val result = ArrayList<TvGuideChannelEntry>(limit)
    var seenKeys = cursor.seenKeys
    var playlistIndex = cursor.playlistIndex
    var categoryIndex = cursor.categoryIndex
    var afterListOrder = cursor.afterListOrder
    var afterRowId = cursor.afterRowId

    while (playlistIndex < plan.size && result.size < limit) {
        val playlistPlan = plan[playlistIndex]
        if (categoryIndex >= playlistPlan.categories.size) {
            // Esta playlist ya no tiene más categorías seleccionadas -- pasar a la siguiente.
            playlistIndex++
            categoryIndex = 0
            afterListOrder = Int.MIN_VALUE
            afterRowId = Long.MIN_VALUE
            continue
        }

        val category = playlistPlan.categories[categoryIndex]
        val remaining = limit - result.size
        val rows = try {
            fetch.fetch(playlistPlan.playlistId, category.filterIds, afterListOrder, afterRowId, remaining)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onSkippedCategory?.invoke(playlistIndex, e)
            emptyList()
        }

        if (rows.isEmpty()) {
            // Sin filas nuevas -- esta categoría ya se agotó (o falló, tratado igual: se salta).
            categoryIndex++
            afterListOrder = Int.MIN_VALUE
            afterRowId = Long.MIN_VALUE
            continue
        }

        var rowIndex = 0
        while (rowIndex < rows.size && result.size < limit) {
            val row = rows[rowIndex]
            afterListOrder = row.listOrder
            afterRowId = row.rowId
            val dedupeKey = if (useCompositeKeys) {
                "${playlistPlan.playlistId}:${ChannelKeyResolver.itemKey(row.item)}"
            } else {
                ChannelKeyResolver.itemKey(row.item)
            }
            if (!seenKeys.contains(dedupeKey)) {
                seenKeys = seenKeys + dedupeKey
                result += TvGuideChannelEntry(
                    item = row.item,
                    playlistId = playlistPlan.playlistId,
                    playlistName = playlistPlan.playlistName,
                    categoryKey = TvGuideConstants.ALL_CHANNELS_ID
                )
            }
            rowIndex++
        }

        if (rowIndex == rows.size && rows.size < remaining) {
            // Se consumió el lote entero y Room devolvió menos de lo pedido -- la categoría se
            // agotó de verdad, no es que `limit` cortara a mitad. Si en cambio rows.size ==
            // remaining, podría haber más: nos quedamos en la MISMA categoría (sin avanzar
            // categoryIndex) y la próxima llamada lo confirma pidiendo después de la última fila
            // vista -- si vuelve vacío, se detecta como agotada en la próxima vuelta.
            categoryIndex++
            afterListOrder = Int.MIN_VALUE
            afterRowId = Long.MIN_VALUE
        }
    }

    val exhausted = playlistIndex >= plan.size
    val nextCursor = if (exhausted) {
        null
    } else {
        TvGuideChannelCursor(playlistIndex, categoryIndex, afterListOrder, afterRowId, seenKeys)
    }
    return result to nextCursor
}
