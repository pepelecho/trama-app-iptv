package com.trama.trama.ui.androidtv.adapter

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.ui.androidtv.viewholder.TvHomeRowViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSearchProgramRowViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSportsEventRowViewHolder
import com.trama.trama.ui.content.model.ProgramItem
import kotlinx.coroutines.CoroutineScope

/**
 * Adapter vertical del buscador en TV. Reutiliza las filas que ya existen -- pósters
 * ([TvHomeRowViewHolder], Inicio/Cine/Series) y eventos deportivos ([TvSportsEventRowViewHolder],
 * Deportes) -- y solo añade la fila de programas EPG. Sin Hero: la posición 0 es contenido real y
 * por encima está el campo de búsqueda, así que D-pad UP desde la fila 0 lo resuelve
 * [onNavigateToSearchField] en los tres tipos de fila.
 */
class TvSearchSectionAdapter(
    private val reminderManager: ReminderManager,
    private val scope: CoroutineScope,
    private val onProgramClick: (ProgramItem, View) -> Unit,
    private val onNavigateToSearchField: () -> Unit,
    private val onNavigateToMenu: (() -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var sections: List<TvSearchSection> = emptyList()

    /** Los resultados llegan sección a sección (cine y series en milisegundos, programas bastante
     * después): DiffUtil con payload para que una sección que llega tarde no invalide las filas ya
     * pintadas ni le quite el foco a la tarjeta enfocada -- mismo criterio que
     * [TvSportsSectionAdapter.submitSections]. */
    fun submitSections(newSections: List<TvSearchSection>) {
        val oldSections = sections
        if (oldSections == newSections) return
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldSections.size
            override fun getNewListSize(): Int = newSections.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldSections[oldPos].key == newSections[newPos].key
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldSections[oldPos] == newSections[newPos]
            override fun getChangePayload(oldPos: Int, newPos: Int): Any = PAYLOAD_REBIND
        }, false)
        sections = newSections
        diff.dispatchUpdatesTo(this)
    }

    override fun getItemViewType(position: Int): Int = when (sections[position]) {
        is TvSearchSection.PosterRow -> VIEW_TYPE_POSTER_ROW
        is TvSearchSection.ProgramRow -> VIEW_TYPE_PROGRAM_ROW
        is TvSearchSection.SportsRow -> VIEW_TYPE_SPORTS_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            VIEW_TYPE_POSTER_ROW -> TvHomeRowViewHolder.from(
                parent = parent,
                onNavigateToTop = onNavigateToSearchField,
                onNavigateToMenu = onNavigateToMenu,
                firstContentRowPosition = 0,
                wrapAtEnd = false,
                shareCardPool = false
            )
            VIEW_TYPE_PROGRAM_ROW -> TvSearchProgramRowViewHolder.from(
                parent = parent,
                onProgramClick = onProgramClick,
                onNavigateToSearchField = onNavigateToSearchField,
                onNavigateToMenu = onNavigateToMenu
            )
            else -> TvSportsEventRowViewHolder.from(
                parent = parent,
                reminderManager = reminderManager,
                scope = scope,
                onNavigateToMenu = onNavigateToMenu,
                onNavigateAboveTop = onNavigateToSearchField,
                wrapAtEnd = false,
                shareCardPool = false
            )
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val section = sections[position]) {
            is TvSearchSection.PosterRow -> (holder as TvHomeRowViewHolder).bind(
                TvHomeSection.PosterRow(title = section.title, items = section.items)
            )
            is TvSearchSection.ProgramRow -> (holder as TvSearchProgramRowViewHolder).bind(section)
            // Sin "ver más": el filtro solo es la identidad que exige la fila de Deportes.
            is TvSearchSection.SportsRow -> (holder as TvSportsEventRowViewHolder).bind(
                TvSportsSection.EventRow(
                    title = section.title,
                    events = section.events,
                    seeMoreFilter = SportsListFilter.MORE
                )
            )
        }
    }

    override fun getItemCount(): Int = sections.size

    companion object {
        private const val VIEW_TYPE_POSTER_ROW = 0
        private const val VIEW_TYPE_PROGRAM_ROW = 1
        private const val VIEW_TYPE_SPORTS_ROW = 2
        private val PAYLOAD_REBIND = Any()
    }
}
