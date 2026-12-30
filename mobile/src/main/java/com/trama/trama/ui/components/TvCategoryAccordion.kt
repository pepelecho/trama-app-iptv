package com.trama.trama.ui.components

import android.annotation.SuppressLint
import android.graphics.Rect
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.playlists.CategoryGroups
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.SelectedCategories
import com.trama.trama.ui.androidtv.options.TvOptionsRows

/**
 * Selección de categorías del asistente de listas en Android TV ([CategorySelectionView] delega
 * aquí cuando corre en un televisor; en móvil no se usa).
 *
 * Tres grupos (Televisión / Películas / Series) en ACORDEÓN, todos cerrados al entrar: con el mando
 * una lista de cientos de casillas obligaba a recorrerlas una a una para llegar a "Continuar". Cada
 * cabecera resume "marcadas de total"; OK la abre (y cierra la que hubiera abierta), y dentro:
 *  - una fila "Seleccionar todos / Quitar todos",
 *  - la lista de categorías, una fila con casilla por cada una (casilla, no interruptor: petición
 *    expresa del usuario, como en móvil),
 *  - BACK cierra el grupo y devuelve el foco a su cabecera, sin tener que subir hasta ella.
 *
 * La lista es un RecyclerView de alto fijo (unas [VISIBLE_ROWS] filas), NO una fila inflada por
 * categoría: la primera versión construía todas las filas al abrir el grupo y, con los cientos de
 * categorías de un proveedor real, bloqueaba el hilo principal varios segundos (pantalla congelada,
 * pulsaciones acumuladas que se ejecutaban de golpe al descongelarse). Así solo existen las filas
 * que se ven. El estado marcado/desmarcado vive en [Group.checked], no en las vistas.
 */
internal class TvCategoryAccordion(private val host: LinearLayout) {

    private inner class Group(val titleRes: Int) {
        lateinit var header: View
        lateinit var content: LinearLayout
        lateinit var selectAllRow: View
        lateinit var list: RecyclerView
        var categories: List<PlaylistCategoryItem> = emptyList()
        val checked = HashSet<String>()
        val adapter = CategoryAdapter(this)
        val expanded get() = content.isVisible
    }

    private val live = Group(R.string.wizard_categories_tv)
    private val vod = Group(R.string.wizard_categories_movies)
    private val series = Group(R.string.wizard_categories_series)
    private val groups = listOf(live, vod, series)

    init {
        groups.forEach(::buildGroup)
    }

    fun bind(catalog: CategoryGroups, selection: SelectedCategories) {
        bindGroup(live, catalog.live, selection.live)
        bindGroup(vod, catalog.vod, selection.vod)
        bindGroup(series, catalog.series, selection.series)
    }

    /** En el orden del catálogo, igual que en móvil. */
    fun selection(): SelectedCategories = SelectedCategories(
        live = selectedIds(live),
        vod = selectedIds(vod),
        series = selectedIds(series)
    )

    private fun selectedIds(group: Group): List<String> =
        group.categories.map { it.id }.filter { it in group.checked }

    private fun buildGroup(group: Group) {
        val context = host.context
        val res = host.resources

        group.header = TvOptionsRows.actionRow(
            parent = host,
            title = context.getString(group.titleRes),
            showChevron = true
        ) { toggle(group) }

        group.content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
            setPadding(res.getDimensionPixelSize(R.dimen.tv_wizard_category_indent), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        group.selectAllRow = TvOptionsRows.actionRow(
            parent = group.content,
            title = "",
            showChevron = false
        ) { toggleAll(group) }
        compact(group.selectAllRow)
        withBackToHeader(group.selectAllRow, group)
        group.content.addView(group.selectAllRow)

        group.list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = group.adapter
            // Sin animación de cambio: "Seleccionar todos" repinta todas las filas visibles a la vez.
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = res.getDimensionPixelSize(R.dimen.tv_wizard_category_row_spacing) }
        }
        group.content.addView(group.list)

        host.addView(group.header)
        host.addView(group.content)
    }

    /** Sustituye por completo las categorías del grupo (checks incluidos): notifyDataSetChanged
     *  es el correcto aquí, no un cambio parcial. */
    @SuppressLint("NotifyDataSetChanged")
    private fun bindGroup(group: Group, categories: List<PlaylistCategoryItem>, selectedIds: List<String>) {
        group.categories = categories
        group.checked.clear()
        val known = categories.mapTo(HashSet()) { it.id }
        selectedIds.filterTo(group.checked) { it in known }
        setExpanded(group, false)

        // Pocas categorías: la lista mide lo que ocupan. Muchas: alto fijo y se desplaza por dentro.
        group.list.layoutParams = group.list.layoutParams.apply {
            height = if (categories.size > VISIBLE_ROWS) {
                host.resources.getDimensionPixelSize(R.dimen.tv_wizard_category_list_height)
            } else {
                ViewGroup.LayoutParams.WRAP_CONTENT
            }
        }
        group.adapter.notifyDataSetChanged()
        group.list.scrollToPosition(0)

        val empty = categories.isEmpty()
        group.header.isFocusable = !empty
        group.header.isFocusableInTouchMode = !empty
        group.header.alpha = if (empty) 0.5f else 1f
        group.header.findViewById<ImageView>(R.id.ivOptionsRowChevron).isVisible = !empty
        renderSummary(group)
        renderSelectAll(group)
    }

    private fun toggle(group: Group) {
        if (group.categories.isEmpty()) return
        val willExpand = !group.expanded
        if (willExpand) {
            groups.filter { it !== group && it.expanded }.forEach { setExpanded(it, false) }
        }
        setExpanded(group, willExpand)
        // Al cerrarse un grupo que estaba por encima, la cabecera pulsada puede quedar fuera de la
        // vista: se pide que vuelva a entrar.
        group.header.post {
            group.header.requestRectangleOnScreen(Rect(0, 0, group.header.width, group.header.height), false)
        }
    }

    private fun setExpanded(group: Group, expanded: Boolean) {
        group.content.isVisible = expanded
        group.header.findViewById<ImageView>(R.id.ivOptionsRowChevron).rotation = if (expanded) 90f else 0f
        group.header.isSelected = expanded
    }

    private fun toggleCategory(group: Group, position: Int, row: View) {
        val id = group.categories.getOrNull(position)?.id ?: return
        val nowChecked = id !in group.checked
        if (nowChecked) group.checked.add(id) else group.checked.remove(id)
        // Directo sobre la fila pulsada, sin notifyItemChanged: no hay rebind ni riesgo de que la
        // fila pierda el foco del mando.
        row.findViewById<CheckBox>(R.id.cbTvWizardCategory).isChecked = nowChecked
        renderSummary(group)
        renderSelectAll(group)
    }

    /**
     * ARRIBA/ABAJO dentro de la lista lo lleva este código, no el sistema. El asistente vive en un
     * NestedScrollView, que gestiona él mismo las flechas buscando el siguiente enfocable entre lo
     * YA dibujado: nunca le pide al RecyclerView que monte la fila siguiente, así que desde la
     * última fila visible (la sexta) el foco saltaba a la cabecera del grupo de después y el resto
     * de categorías era inalcanzable. Aquí se desplaza la lista hasta [target] y se enfoca.
     */
    private fun moveFocusTo(group: Group, target: Int) {
        val list = group.list
        val laidOut = list.findViewHolderForAdapterPosition(target)
        if (laidOut != null) {
            // Si asoma solo a medias, el propio RecyclerView la termina de meter en pantalla.
            laidOut.itemView.requestFocus()
            return
        }
        list.scrollToPosition(target)
        list.post { list.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus() }
    }

    private fun toggleAll(group: Group) {
        val selectAll = group.checked.size < group.categories.size
        group.checked.clear()
        if (selectAll) group.categories.mapTo(group.checked) { it.id }
        group.adapter.notifyItemRangeChanged(0, group.categories.size)
        renderSummary(group)
        renderSelectAll(group)
    }

    private fun renderSummary(group: Group) {
        val context = host.context
        val trailing = if (group.categories.isEmpty()) {
            context.getString(R.string.wizard_categories_empty)
        } else {
            context.getString(R.string.tv_wizard_categories_count, group.checked.size, group.categories.size)
        }
        TvOptionsRows.updateTrailing(group.header, trailing)
    }

    private fun renderSelectAll(group: Group) {
        val allChecked = group.categories.isNotEmpty() && group.checked.size == group.categories.size
        TvOptionsRows.updateTitle(
            group.selectAllRow,
            host.context.getString(
                if (allChecked) R.string.tv_options_sports_channel_deselect_all
                else R.string.tv_options_sports_channel_select_all
            )
        )
    }

    /** Filas de categoría más bajas que las de Opciones: caben más en el alto de la lista. */
    private fun compact(row: View) {
        val res = row.resources
        row.minimumHeight = res.getDimensionPixelSize(R.dimen.tv_wizard_category_row_min_height)
        val vertical = res.getDimensionPixelSize(R.dimen.tv_wizard_category_row_padding_vertical)
        row.setPadding(row.paddingLeft, vertical, row.paddingRight, vertical)
        (row.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin =
            res.getDimensionPixelSize(R.dimen.tv_wizard_category_row_spacing)
    }

    /**
     * BACK dentro de un grupo abierto lo cierra y enfoca su cabecera. Se consume también el
     * ACTION_DOWN: si no, la Activity recibe la pulsación completa y retrocede de paso.
     */
    private fun withBackToHeader(row: View, group: Group) {
        val activate = row.getTag(R.id.tag_tv_options_row_key) as? View.OnKeyListener
        row.setOnKeyListener { view, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_BACK) {
                return@setOnKeyListener activate?.onKey(view, keyCode, event) == true
            }
            if (event.action == KeyEvent.ACTION_UP && group.expanded) {
                group.header.requestFocus()
                toggle(group)
            }
            true
        }
    }

    private inner class CategoryAdapter(private val group: Group) :
        RecyclerView.Adapter<CategoryAdapter.RowHolder>() {

        inner class RowHolder(val row: View) : RecyclerView.ViewHolder(row)

        override fun getItemCount(): Int = group.categories.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowHolder {
            val row = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_tv_wizard_category_row, parent, false)
            // Fondo mutado por fila: el selector comparte estado entre vistas y, sin esto, dos filas
            // podían pintar el aro de foco a la vez (mismo motivo que TvOptionsRows.wireActivate).
            row.background?.mutate()
            val holder = RowHolder(row)

            fun toggleThisRow() {
                val position = holder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) toggleCategory(group, position, row)
            }
            row.setOnClickListener { toggleThisRow() }
            row.setOnKeyListener { _, keyCode, event ->
                val down = event.action == KeyEvent.ACTION_DOWN
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        // Sin repetición: mantener OK pulsado no debe marcar y desmarcar en bucle.
                        if (down && event.repeatCount == 0) toggleThisRow()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP -> {
                        val position = holder.bindingAdapterPosition
                        val target = if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) position + 1 else position - 1
                        // Fuera de rango (ARRIBA en la primera, ABAJO en la última): se deja al
                        // sistema, que sale a "Seleccionar todos" o a la cabecera siguiente.
                        if (position == RecyclerView.NO_POSITION || target !in group.categories.indices) {
                            false
                        } else {
                            if (down) moveFocusTo(group, target)
                            true
                        }
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        // Se consume también el ACTION_DOWN: si no, la Activity recibe la pulsación
                        // completa y retrocede de paso.
                        if (!down && group.expanded) {
                            group.header.requestFocus()
                            toggle(group)
                        }
                        true
                    }
                    else -> false
                }
            }
            return holder
        }

        override fun onBindViewHolder(holder: RowHolder, position: Int) {
            val category = group.categories[position]
            holder.row.findViewById<TextView>(R.id.tvTvWizardCategoryName).text = category.name
            holder.row.findViewById<CheckBox>(R.id.cbTvWizardCategory).apply {
                isChecked = category.id in group.checked
                // Sin animación al reciclar: la casilla de otra categoría no debe "deslizarse".
                jumpDrawablesToCurrentState()
            }
        }
    }

    private companion object {
        /** Filas de categoría visibles a la vez; debe cuadrar con `tv_wizard_category_list_height`. */
        const val VISIBLE_ROWS = 6
    }
}
