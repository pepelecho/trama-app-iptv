package com.trama.trama.ui.androidtv.navigation

import android.view.KeyEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.core.util.TramaLog
import java.util.WeakHashMap

/**
 * Navegación D-pad compartida para filas horizontales TV y saltos desde el Hero.
 * Centraliza wrap-around, acceso al menú desde el primer ítem, foco fiable tras scroll y
 * movimiento vertical entre filas preservando la columna.
 */
object TvDpadNavigation {

    /** Generación de la petición de foco pendiente más reciente por RecyclerView. Pulsando D-pad
     * muy rápido se pueden solapar varias llamadas a [requestFocusWhenReady] sobre la misma fila;
     * sin esto, una petición antigua que tarda varios frames en encontrar su ViewHolder (porque
     * aún no estaba adjunto) podía resolverse DESPUÉS de una más reciente y "robar" el foco de
     * vuelta a una posición anterior — clave de la fila que a veces retrocedía al navegar rápido.
     * WeakHashMap para no retener RecyclerViews de filas ya destruidas. */
    private val focusGenerations = WeakHashMap<RecyclerView, Int>()

    /**
     * @return true si el evento quedó consumido.
     */
    fun handleHorizontalRowKey(
        viewHolder: RecyclerView.ViewHolder,
        keyCode: Int,
        event: KeyEvent,
        onNavigateToTop: (() -> Boolean)? = null,
        onNavigateToMenu: (() -> Unit)? = null,
        /** DERECHA en la última tarjeta cargada: si devuelve true (quedan más páginas, ya
         * disparó su carga) el evento se consume sin moverse, en vez de hacer wrap-around a la
         * primera tarjeta — evita "perder" al usuario mientras la siguiente página aún carga. */
        onEndReached: (() -> Boolean)? = null,
        /** Posición de la primera fila de contenido real en el RecyclerView externo -- 1 en
         * pantallas con Hero (posición 0 reservada para él, ver comentario de
         * [focusAdjacentContentRow]), 0 en pantallas sin Hero (p. ej. Deportes), donde la propia
         * fila 0 debe poder recibir el foco con D-pad UP/DOWN igual que cualquier otra. */
        topRowPosition: Int = 1
    ): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val row = viewHolder.itemView.parent as? RecyclerView ?: return false
        val position = viewHolder.bindingAdapterPosition
        val count = row.adapter?.itemCount ?: 0
        // Justo tras insertar una página nueva (notifyItemRangeInserted), puede quedar un layout
        // pendiente en el que bindingAdapterPosition todavía no está resuelto. Antes esto
        // devolvía false ("no consumido"), y Android, al no tener quién gestione la tecla,
        // ejecutaba su propio focusSearch() de sistema — un algoritmo geométrico ajeno al
        // reciclaje de RecyclerView que podía aterrizar en cualquier posición "cercana" según
        // límites obsoletos. Consumir sin moverse es mucho más seguro que dejarlo en manos del
        // buscador de foco por defecto: como mucho se pierde una pulsación durante ese instante.
        if (position == RecyclerView.NO_POSITION || count <= 0) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG key=$keyCode NO_POSITION/count<=0 (count=$count) -> swallow")
            }
            return true
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (position == 0) {
                    onNavigateToMenu?.invoke()
                    true
                } else {
                    if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG LEFT pos=$position count=$count -> to=${position - 1}")
                    focusRowItem(row, from = position, to = position - 1)
                    true
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (position >= count - 1) {
                    val handled = onEndReached?.invoke() == true
                    if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG RIGHT pos=$position count=$count AT_END onEndReached=$handled")
                    if (!handled) {
                        focusRowItem(row, from = position, to = 0)
                    }
                } else {
                    if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG RIGHT pos=$position count=$count -> to=${position + 1}")
                    focusRowItem(row, from = position, to = position + 1)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (onNavigateToTop?.invoke() == true) {
                    true
                } else {
                    focusAdjacentContentRow(viewHolder, direction = -1, topRowPosition = topRowPosition)
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN ->
                focusAdjacentContentRow(viewHolder, direction = 1, topRowPosition = topRowPosition)
            else -> false
        }
    }

    /** Baja del Hero a la primera tarjeta de la primera fila de contenido. */
    fun focusFirstCardInContentRow(outerRecyclerView: RecyclerView, rowPosition: Int = 1) {
        if (rowPosition < 0 || rowPosition >= (outerRecyclerView.adapter?.itemCount ?: 0)) return
        outerRecyclerView.smoothScrollToPosition(rowPosition)
        requestFocusWhenReady(outerRecyclerView, rowPosition) { rowRoot ->
            val rowRv = rowRoot.findViewById<RecyclerView>(R.id.rowRecycler) ?: return@requestFocusWhenReady
            focusRowItem(rowRv, from = -1, to = 0)
        }
    }

    fun focusRowItem(row: RecyclerView, from: Int, to: Int) {
        if (to < 0) return
        val count = row.adapter?.itemCount ?: 0
        if (to >= count) return

        // Siempre instantáneo: con D-pad rápido, varias smoothScrollToPosition solapándose (una
        // por cada pulsación, antes de que la anterior termine su animación de varios frames)
        // agravaban el reciclaje agresivo de la tarjeta enfocada (ver ROW_VIEW_CACHE_SIZE en
        // TvChannelSliderRowViewHolder) — confirmado con logs: la posición enfocada aparecía
        // "saltando" varias tarjetas atrás sin que ninguna llamada la moviera ahí. Un solo paso
        // lateral no necesita animación para verse fluido.
        val wrapsToStart = from >= 0 && from == count - 1 && to == 0
        row.scrollToPosition(to)
        if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG focusRowItem from=$from to=$to count=$count wraps=$wrapsToStart")
        requestFocusWhenReady(row, to)
    }

    /**
     * Mueve el foco a la fila de contenido anterior/siguiente intentando conservar la columna.
     * @return true si el evento debe considerarse consumido.
     */
    private fun focusAdjacentContentRow(
        viewHolder: RecyclerView.ViewHolder,
        direction: Int,
        topRowPosition: Int = 1
    ): Boolean {
        val horizontalRv = viewHolder.itemView.parent as? RecyclerView ?: return false
        val rowRoot = horizontalRv.parent as? View ?: return false
        val outerRv = rowRoot.parent as? RecyclerView ?: return false
        val rowPos = outerRv.getChildAdapterPosition(rowRoot)
        if (rowPos == RecyclerView.NO_POSITION) return false

        val targetRow = rowPos + direction
        // Con Hero (posición 0 reservada, [topRowPosition]=1 por defecto): UP desde la primera
        // fila de contenido lo resuelve onNavigateToTop, no este método. Sin Hero
        // ([topRowPosition]=0), la fila 0 sí es contenido real y puede recibir el foco aquí.
        if (targetRow < topRowPosition) return false
        val total = outerRv.adapter?.itemCount ?: 0
        if (targetRow >= total) return true // borde inferior: no escapar el foco

        val column = viewHolder.bindingAdapterPosition.coerceAtLeast(0)
        outerRv.smoothScrollToPosition(targetRow)
        requestFocusWhenReady(outerRv, targetRow) { targetRowRoot ->
            val rowRv = targetRowRoot.findViewById<RecyclerView>(R.id.rowRecycler) ?: return@requestFocusWhenReady
            val targetCount = rowRv.adapter?.itemCount ?: 0
            if (targetCount <= 0) return@requestFocusWhenReady
            focusRowItem(rowRv, from = -1, to = column.coerceAtMost(targetCount - 1))
        }
        return true
    }

    private fun requestFocusWhenReady(
        recyclerView: RecyclerView,
        position: Int,
        onReady: ((View) -> Unit)? = null
    ) {
        val generation = (focusGenerations[recyclerView] ?: 0) + 1
        focusGenerations[recyclerView] = generation
        var attempts = 0
        fun tryFocus() {
            // Una petición de foco más reciente sobre esta misma fila ya la superó: abandonar en
            // silencio en vez de robarle el foco de vuelta a una posición antigua.
            if (focusGenerations[recyclerView] != generation) {
                if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG requestFocusWhenReady gen=$generation pos=$position STALE (current=${focusGenerations[recyclerView]}) -> drop")
                return
            }
            val holder = recyclerView.findViewHolderForAdapterPosition(position)
            val itemView = holder?.itemView
            if (itemView != null) {
                if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG requestFocusWhenReady gen=$generation pos=$position attempts=$attempts -> requestFocus (currentFocus before=${recyclerView.findContainingViewHolder(recyclerView.focusedChild ?: itemView)?.bindingAdapterPosition})")
                if (onReady != null) onReady(itemView) else itemView.requestFocus()
            } else if (attempts++ < FOCUS_ATTEMPTS) {
                recyclerView.post { tryFocus() }
            } else {
                if (DIAG_LOGS) TramaLog.d(LOG_TAG, "DIAG requestFocusWhenReady gen=$generation pos=$position GAVE UP after $attempts attempts")
            }
        }
        recyclerView.post { tryFocus() }
    }

    private const val FOCUS_ATTEMPTS = 8
    private const val LOG_TAG = "TvDpadNav"

    /**
     * Trazas DIAG del bug de foco en filas de canales. Apagadas por defecto: salen varias por cada
     * pulsación del mando y, como logd recorta primero a la app más ruidosa, borraban del logcat
     * las pocas líneas que importan de otros sitios (despertar, arranque automático). Poner a
     * `true` solo mientras se investiga el foco.
     */
    private const val DIAG_LOGS = false
}
