package com.trama.trama.ui.content

import android.widget.Toast
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.CatalogDetailsIntent
import com.trama.trama.ui.components.NoticeBannerView
import com.trama.trama.ui.content.adapter.MovieGridAdapter
import com.trama.trama.ui.content.adapter.ProgramAdapter
import com.trama.trama.ui.content.adapter.SportsEventAdapter
import com.trama.trama.ui.content.model.MovieGridItem
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.content.mylist.MyListActions
import com.trama.trama.ui.content.mylist.MyListRow
import com.trama.trama.ui.content.mylist.MyListRowFormatter
import com.trama.trama.ui.content.mylist.MyListRowsBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class MyListContentLoader(
    private val repository: MyListRepository,
    private val rowsBuilder: MyListRowsBuilder,
    private val reminderManager: ReminderManager,
    private val watchHistoryRepository: WatchHistoryRepository,
    private val scope: CoroutineScope
) {

    /** Posiciones del desplegable de MyListFragment (mismo orden que las secciones de TV). */
    suspend fun load(inflater: LayoutInflater, container: FrameLayout, position: Int): View {
        return when (position) {
            0 -> loadRows(inflater, container, rowsBuilder.reminders(), R.string.my_list_empty_reminders)
            1 -> loadRows(inflater, container, rowsBuilder.programs(), R.string.my_list_empty_programs)
            2 -> loadMoviesGrid(
                inflater,
                container,
                watchHistoryRepository.mergePlaybackProgress(repository.getCatalogItems(CatalogKind.MOVIES)),
                R.string.my_list_empty_movies
            )
            3 -> loadSeriesGrid(
                inflater,
                container,
                watchHistoryRepository.mergePlaybackProgress(repository.getCatalogItems(CatalogKind.SERIES)),
                R.string.my_list_empty_series
            )
            4 -> loadSportsEvents(inflater, container, repository.getSportsEvents())
            else -> loadRows(inflater, container, emptyList(), R.string.my_list_empty_reminders)
        }
    }

    /**
     * Recordatorios o programas guardados, por hora (agrupados por día), con su estado. Al desplegar
     * una fila: "Ver" (canal en emisión o, si no, desde el principio por catch-up) y quitar.
     */
    private fun loadRows(
        inflater: LayoutInflater,
        container: FrameLayout,
        rows: List<MyListRow>,
        emptyMessageRes: Int
    ): View {
        val view = inflater.inflate(R.layout.layout_content_1, container, false)
        val recyclerView: RecyclerView = view.findViewById(R.id.recyclerViewMyPrograms)
        val emptyBanner: NoticeBannerView = view.findViewById(R.id.emptyStateBanner)
        val now = System.currentTimeMillis()
        val rowsByKey = rows.associateBy { it.key }
        val items = rows.map { MyListRowFormatter.toScheduleItem(container.context, it, now) }
        bindEmptyState(emptyBanner, recyclerView, items.isEmpty(), emptyMessageRes)
        recyclerView.layoutManager = LinearLayoutManager(container.context)
        recyclerView.adapter = ProgramAdapter(
            items = items.toMutableList(),
            onRemoveItem = fun(item) {
                val row = item.sourceKey?.let(rowsByKey::get) ?: return
                scope.launch {
                    val removed = if (row.isReminder) {
                        repository.removeReminderByKey(row.key)
                    } else {
                        repository.removeTvProgramByKey(row.key)
                    }
                    if (removed) {
                        Toast.makeText(
                            container.context,
                            if (row.isReminder) R.string.tv_reminder_removed else R.string.my_list_item_removed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onPlayItem = fun(item) {
                val row = item.sourceKey?.let(rowsByKey::get) ?: return
                val activity = container.context as? FragmentActivity ?: return
                if (row.canWatchLive) {
                    MyListActions.watchLive(activity, row)
                } else if (row.canWatchCatchup()) {
                    scope.launch { MyListActions.watchFromStart(activity, row) }
                }
            }
        )
        return view
    }

    private fun loadMoviesGrid(
        inflater: LayoutInflater,
        container: FrameLayout,
        items: List<CatalogItem>,
        emptyMessageRes: Int
    ): View = loadCatalogGrid(inflater, container, items, emptyMessageRes)

    private fun loadSeriesGrid(
        inflater: LayoutInflater,
        container: FrameLayout,
        items: List<CatalogItem>,
        emptyMessageRes: Int
    ): View = loadCatalogGrid(inflater, container, items, emptyMessageRes)

    private fun loadCatalogGrid(
        inflater: LayoutInflater,
        container: FrameLayout,
        items: List<CatalogItem>,
        emptyMessageRes: Int
    ): View {
        val view = inflater.inflate(R.layout.layout_content_3, container, false)
        val recyclerView: RecyclerView = view.findViewById(R.id.mi_lista_movies_recyclerview)
        val emptyBanner: NoticeBannerView = view.findViewById(R.id.emptyStateBanner)
        val movies = items.map { item ->
            MovieGridItem(
                title = item.name,
                description = item.plot,
                imageUrl = item.cover.orEmpty(),
                sourceKey = "${item.kind.name}:${item.id}:${item.playlistId ?: 0L}",
                sourceItem = item,
                number = item.number,
                progress = item.progress
            )
        }
        bindEmptyState(emptyBanner, recyclerView, movies.isEmpty(), emptyMessageRes)
        val displayMetrics = view.context.resources.displayMetrics
        val columns = when {
            displayMetrics.widthPixels >= 1800 -> 4
            displayMetrics.widthPixels >= 1200 -> 2
            else -> 2
        }
        recyclerView.layoutManager = GridLayoutManager(view.context, columns)
        recyclerView.adapter = MovieGridAdapter(
            movies = movies,
            onRemoveMovie = fun(movie) {
                val sourceKey = movie.sourceKey ?: return
                val item = items.firstOrNull {
                    "${it.kind.name}:${it.id}:${it.playlistId ?: 0L}" == sourceKey
                } ?: return
                scope.launch {
                    val removed = repository.removeCatalogItem(item)
                    if (removed) {
                        Toast.makeText(
                            view.context,
                            R.string.my_list_item_removed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onItemClick = click@{ movie ->
                val sourceItem = movie.sourceItem ?: return@click
                view.context.startActivity(CatalogDetailsIntent.create(view.context, sourceItem))
            },
            watchHistoryRepository = watchHistoryRepository
        )
        return view
    }

    private fun loadSportsEvents(
        inflater: LayoutInflater,
        container: FrameLayout,
        events: List<SportsEvent>
    ): View {
        val view = inflater.inflate(R.layout.layout_content_5, container, false)
        val recyclerView: RecyclerView = view.findViewById(R.id.eventsRecyclerView)
        val emptyBanner: NoticeBannerView = view.findViewById(R.id.emptyStateBanner)
        bindEmptyState(emptyBanner, recyclerView, events.isEmpty(), R.string.my_list_empty_sports)
        recyclerView.layoutManager = LinearLayoutManager(container.context)
        recyclerView.adapter = SportsEventAdapter(events, reminderManager, scope)
        return view
    }

    private fun bindEmptyState(
        emptyBanner: NoticeBannerView,
        recyclerView: RecyclerView,
        isEmpty: Boolean,
        messageRes: Int
    ) {
        if (isEmpty) {
            emptyBanner.visibility = View.VISIBLE
            emptyBanner.setMessage(emptyBanner.context.getString(messageRes))
            recyclerView.visibility = View.GONE
        } else {
            emptyBanner.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
        }
    }
}
