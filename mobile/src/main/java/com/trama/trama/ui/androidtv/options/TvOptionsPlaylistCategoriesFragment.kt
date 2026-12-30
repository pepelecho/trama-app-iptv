package com.trama.trama.ui.androidtv.options

import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.model.playlists.CategoryGroups
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.SelectedCategories
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.model.playlists.orderCategoriesBySavedIds
import com.trama.trama.ui.common.requireAppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Gestión de categorías TV: UI inmediata + carga paralela por kind + RecyclerView.
 * Se abre como hijo de [TvOptionsPlaylistEditorFragment] (no destruye el editor).
 */
class TvOptionsPlaylistCategoriesFragment : Fragment() {

    private var playlistId: Long = 0L
    private lateinit var adapter: TvOptionsCategoryAdapter
    private lateinit var recycler: RecyclerView
    private lateinit var loading: View
    private lateinit var empty: TextView
    private lateinit var done: TextView
    private lateinit var reorder: TextView
    private lateinit var hint: TextView

    private var stored = StoredCategorySelection(SelectedCategories())
    private var catalog = CategoryGroups()
    private val builtRows = mutableListOf<TvCategoryRow>()
    private var focusedOnce = false
    /** true cuando las 3 categorías (LIVE/VOD/SERIES) han terminado de cargar. */
    private var catalogLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playlistId = requireArguments().getLong(ARG_PLAYLIST_ID)
        stored = SelectedCategoriesCodec.decode(requireArguments().getString(ARG_SELECTION))
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_tv_options_playlist_categories, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        loading = view.findViewById(R.id.tvCategoriesLoadingContainer)
        empty = view.findViewById(R.id.tvCategoriesEmpty)
        recycler = view.findViewById(R.id.rvCategories)
        done = view.findViewById(R.id.btnCategoriesDone)
        reorder = view.findViewById(R.id.btnCategoriesReorder)
        hint = view.findViewById(R.id.tvCategoriesHint)
        done.setTextColor(requireContext().getColorStateList(R.color.tv_primary_btn_text))

        adapter = TvOptionsCategoryAdapter(
            onToggle = { },
            onReordered = { adapterPos ->
                recycler.post {
                    recycler.findViewHolderForAdapterPosition(adapterPos)?.itemView?.requestFocus()
                }
            }
        )
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter
        recycler.itemAnimator = null

        // UI inmediata: título + loading (layout ya tiene título/hint).
        loading.isVisible = true
        empty.isVisible = false
        recycler.isVisible = true
        done.isVisible = true

        reorder.setOnClickListener { toggleReorderMode() }
        reorder.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    toggleReorderMode(); true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    val last = adapter.itemCount - 1
                    if (last >= 0) {
                        recycler.findViewHolderForAdapterPosition(last)?.itemView?.requestFocus()
                            ?: recycler.requestFocus()
                    }
                    true
                }
                else -> false
            }
        }

        done.setOnClickListener { finishWithResult() }
        done.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    finishWithResult()
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    val last = adapter.itemCount - 1
                    if (last >= 0) {
                        recycler.findViewHolderForAdapterPosition(last)?.itemView?.requestFocus()
                            ?: recycler.requestFocus()
                    }
                    true
                }
                else -> false
            }
        }

        loadCategoriesIncremental()
    }

    fun onHostBack(): Boolean {
        // En modo reordenar, BACK solo sale del modo (no cierra la pantalla).
        if (adapter.reorderMode) {
            toggleReorderMode()
            return true
        }
        // F2.2: BACK antes de que el catálogo haya cargado → cerrar SIN emitir resultado (no pisar
        // la selección guardada con una lista vacía).
        if (!catalogLoaded) {
            parentFragmentManager.popBackStack()
            return true
        }
        finishWithResult()
        return true
    }

    private fun toggleReorderMode() {
        val enabled = !adapter.reorderMode
        adapter.setReorderMode(enabled)
        reorder.setText(
            if (enabled) R.string.tv_options_categories_reorder_exit
            else R.string.tv_options_categories_reorder
        )
        hint.setText(
            if (enabled) R.string.tv_options_categories_hint_reorder
            else R.string.tv_options_categories_hint
        )
    }

    private fun loadCategoriesIncremental() {
        viewLifecycleOwner.lifecycleScope.launch {
            val repo = requireAppContainer().playlistRepository
            val liveDeferred = async(Dispatchers.IO) {
                repo.loadCategoriesForKind(playlistId, CategoryKind.LIVE)
            }
            val vodDeferred = async(Dispatchers.IO) {
                repo.loadCategoriesForKind(playlistId, CategoryKind.VOD)
            }
            val seriesDeferred = async(Dispatchers.IO) {
                repo.loadCategoriesForKind(playlistId, CategoryKind.SERIES)
            }

            val live = liveDeferred.await()
            if (!isAdded) return@launch
            catalog = catalog.copy(live = live)
            appendGroup(
                title = getString(R.string.wizard_categories_tv),
                kind = TvCategoryRow.Kind.LIVE,
                items = live,
                selectedIds = stored.selection.live.toSet(),
                order = stored.liveOrder()
            )
            publishRows(stillLoading = true)

            val vod = vodDeferred.await()
            if (!isAdded) return@launch
            catalog = catalog.copy(vod = vod)
            appendGroup(
                title = getString(R.string.wizard_categories_movies),
                kind = TvCategoryRow.Kind.VOD,
                items = vod,
                selectedIds = stored.selection.vod.toSet(),
                order = stored.vodOrder()
            )
            publishRows(stillLoading = true)

            val series = seriesDeferred.await()
            if (!isAdded) return@launch
            catalog = catalog.copy(series = series)
            appendGroup(
                title = getString(R.string.wizard_categories_series),
                kind = TvCategoryRow.Kind.SERIES,
                items = series,
                selectedIds = stored.selection.series.toSet(),
                order = stored.seriesOrder()
            )
            catalogLoaded = true
            publishRows(stillLoading = false)
        }
    }

    private fun appendGroup(
        title: String,
        kind: TvCategoryRow.Kind,
        items: List<PlaylistCategoryItem>,
        selectedIds: Set<String>,
        order: List<String>
    ) {
        if (items.isEmpty()) return
        builtRows.add(TvCategoryRow.Header(title))
        orderCategoriesBySavedIds(items, order).forEach { item ->
            builtRows.add(
                TvCategoryRow.Item(
                    kind = kind,
                    category = item,
                    selected = item.id in selectedIds
                )
            )
        }
    }

    private fun publishRows(stillLoading: Boolean) {
        loading.isVisible = stillLoading && builtRows.none { it is TvCategoryRow.Item }
        val hasItems = builtRows.any { it is TvCategoryRow.Item }
        empty.isVisible = !stillLoading && !hasItems
        recycler.isVisible = hasItems
        adapter.submitList(builtRows.toList())
        if (hasItems && !focusedOnce) {
            focusedOnce = true
            recycler.post { focusFirstItem() }
        } else if (!stillLoading && !hasItems) {
            done.post { done.requestFocus() }
        }
    }

    private fun focusFirstItem() {
        for (i in 0 until adapter.itemCount) {
            val holder = recycler.findViewHolderForAdapterPosition(i) ?: continue
            if (holder.itemView.isFocusable) {
                holder.itemView.requestFocus()
                return
            }
        }
        done.requestFocus()
    }

    private fun finishWithResult() {
        // No emitir un resultado si el catálogo aún no cargó (pisaría la selección guardada).
        if (!catalogLoaded) {
            parentFragmentManager.popBackStack()
            return
        }
        val items = adapter.currentItems()
        val live = items.filter { it.kind == TvCategoryRow.Kind.LIVE && it.selected }.map { it.category.id }
        val vod = items.filter { it.kind == TvCategoryRow.Kind.VOD && it.selected }.map { it.category.id }
        val series = items.filter { it.kind == TvCategoryRow.Kind.SERIES && it.selected }.map { it.category.id }
        val liveOrder = items.filter { it.kind == TvCategoryRow.Kind.LIVE }.map { it.category.id }
        val vodOrder = items.filter { it.kind == TvCategoryRow.Kind.VOD }.map { it.category.id }
        val seriesOrder = items.filter { it.kind == TvCategoryRow.Kind.SERIES }.map { it.category.id }
        val result = StoredCategorySelection(
            selection = SelectedCategories(live = live, vod = vod, series = series),
            displayOrder = SelectedCategories(live = liveOrder, vod = vodOrder, series = seriesOrder),
            catalog = catalog
        )
        // Resultado hacia el editor padre (mismo FragmentManager = childFM del editor).
        parentFragmentManager.setFragmentResult(
            REQUEST_KEY,
            bundleOf(RESULT_SELECTION to SelectedCategoriesCodec.encode(result))
        )
        parentFragmentManager.popBackStack()
    }

    companion object {
        const val REQUEST_KEY = "tv_options_categories_result"
        const val RESULT_SELECTION = "selection"
        private const val ARG_PLAYLIST_ID = "playlist_id"
        private const val ARG_SELECTION = "selection"

        fun newInstance(playlistId: Long, encodedSelection: String) =
            TvOptionsPlaylistCategoriesFragment().apply {
                arguments = Bundle().apply {
                    putLong(ARG_PLAYLIST_ID, playlistId)
                    putString(ARG_SELECTION, encodedSelection)
                }
            }
    }
}
