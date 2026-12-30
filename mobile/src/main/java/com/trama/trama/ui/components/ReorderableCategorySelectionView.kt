package com.trama.trama.ui.components

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import com.trama.trama.R
import com.trama.trama.data.model.playlists.CategoryGroups
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.SelectedCategories
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.model.playlists.displayLabel
import com.trama.trama.data.model.playlists.orderCategoriesBySavedIds
import com.trama.trama.data.model.playlists.resolveCategoriesForDisplay
import com.trama.trama.databinding.ViewReorderableCategorySelectionBinding

class ReorderableCategorySelectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding: ViewReorderableCategorySelectionBinding =
        ViewReorderableCategorySelectionBinding.inflate(LayoutInflater.from(context), this)

    private var onSelectionChanged: (() -> Unit)? = null

    private val liveState = SectionState()
    private val vodState = SectionState()
    private val seriesState = SectionState()

    private val liveAdapter = ReorderableCategoryAdapter(
        ::startLiveDrag,
        { onLiveSelectionChanged(it) },
        { onLiveOrderChanged() }
    )
    private val vodAdapter = ReorderableCategoryAdapter(
        ::startVodDrag,
        { onVodSelectionChanged(it) },
        { onVodOrderChanged() }
    )
    private val seriesAdapter = ReorderableCategoryAdapter(
        ::startSeriesDrag,
        { onSeriesSelectionChanged(it) },
        { onSeriesOrderChanged() }
    )

    private var liveTouchHelper: androidx.recyclerview.widget.ItemTouchHelper? = null
    private var vodTouchHelper: androidx.recyclerview.widget.ItemTouchHelper? = null
    private var seriesTouchHelper: androidx.recyclerview.widget.ItemTouchHelper? = null

    init {
        orientation = VERTICAL
        configureForAccordionEditor()
        setupRecycler(binding.rvLiveCategories, liveAdapter) { helper -> liveTouchHelper = helper }
        setupRecycler(binding.rvVodCategories, vodAdapter) { helper -> vodTouchHelper = helper }
        setupRecycler(binding.rvSeriesCategories, seriesAdapter) { helper -> seriesTouchHelper = helper }
        binding.btnLiveToggleAll.setOnClickListener { toggleAll(liveState, liveAdapter, binding.btnLiveToggleAll) }
        binding.btnVodToggleAll.setOnClickListener { toggleAll(vodState, vodAdapter, binding.btnVodToggleAll) }
        binding.btnSeriesToggleAll.setOnClickListener { toggleAll(seriesState, seriesAdapter, binding.btnSeriesToggleAll) }
    }

    /**
     * "Seleccionar todo / Deseleccionar todo" de un grupo: si queda alguna categoría sin marcar,
     * las marca todas; si ya están todas, las desmarca. Pasa por el mismo [SectionState] que las
     * casillas sueltas, así que el orden y el "editado por el usuario" se conservan igual.
     */
    private fun toggleAll(state: SectionState, adapter: ReorderableCategoryAdapter, toggleView: TextView) {
        val items = adapter.currentItems()
        if (items.isEmpty()) return
        val selectAll = items.any { !it.selected }
        val updated = items.map { it.copy(selected = selectAll) }
        state.applySelectionToAll(updated.map { it.id }, selectAll)
        adapter.submitList(updated)
        renderToggleAll(state, adapter, toggleView)
        notifySelectionChanged()
    }

    private fun renderToggleAll(state: SectionState, adapter: ReorderableCategoryAdapter, toggleView: TextView) {
        val total = adapter.currentItems().size
        val allSelected = total > 0 && adapter.currentItems().all { it.id in state.selectedIds }
        toggleView.setText(if (allSelected) R.string.category_deselect_all else R.string.category_select_all)
    }

    fun configureForAccordionEditor() {
        setSectionVisibility(showLive = true, showVod = true, showSeries = true)
        setUnboundedListHeight(enabled = false)
    }

    fun setSectionVisibility(showLive: Boolean, showVod: Boolean, showSeries: Boolean) {
        binding.layoutLiveHeader.visibility = if (showLive) VISIBLE else GONE
        binding.rvLiveCategories.visibility = if (showLive) VISIBLE else GONE
        if (!showLive) binding.tvLiveEmpty.visibility = GONE

        binding.layoutVodHeader.visibility = if (showVod) VISIBLE else GONE
        binding.rvVodCategories.visibility = if (showVod) VISIBLE else GONE
        if (!showVod) binding.tvVodEmpty.visibility = GONE

        binding.layoutSeriesHeader.visibility = if (showSeries) VISIBLE else GONE
        binding.rvSeriesCategories.visibility = if (showSeries) VISIBLE else GONE
        if (!showSeries) binding.tvSeriesEmpty.visibility = GONE
    }

    fun setUnboundedListHeight(enabled: Boolean) {
        val height = if (enabled) {
            LayoutParams.WRAP_CONTENT
        } else {
            resources.getDimensionPixelSize(R.dimen.category_editor_list_max_height)
        }
        listOf(
            binding.rvLiveCategories,
            binding.rvVodCategories,
            binding.rvSeriesCategories
        ).forEach { recyclerView ->
            recyclerView.layoutParams = recyclerView.layoutParams.apply { this.height = height }
            recyclerView.isNestedScrollingEnabled = !enabled
        }
    }

    fun bind(categories: CategoryGroups, stored: StoredCategorySelection) {
        bind(
            live = categories.live,
            vod = categories.vod,
            series = categories.series,
            stored = stored
        )
    }

    fun bind(
        live: List<PlaylistCategoryItem>,
        vod: List<PlaylistCategoryItem>,
        series: List<PlaylistCategoryItem>,
        stored: StoredCategorySelection
    ) {
        bindSection(
            categories = live,
            orderedIds = stored.liveOrder(),
            selectedIds = stored.selection.live,
            state = liveState,
            adapter = liveAdapter,
            listView = binding.rvLiveCategories,
            emptyView = binding.tvLiveEmpty,
            headerView = binding.layoutLiveHeader,
            toggleView = binding.btnLiveToggleAll
        )
        bindSection(
            categories = vod,
            orderedIds = stored.vodOrder(),
            selectedIds = stored.selection.vod,
            state = vodState,
            adapter = vodAdapter,
            listView = binding.rvVodCategories,
            emptyView = binding.tvVodEmpty,
            headerView = binding.layoutVodHeader,
            toggleView = binding.btnVodToggleAll
        )
        bindSection(
            categories = series,
            orderedIds = stored.seriesOrder(),
            selectedIds = stored.selection.series,
            state = seriesState,
            adapter = seriesAdapter,
            listView = binding.rvSeriesCategories,
            emptyView = binding.tvSeriesEmpty,
            headerView = binding.layoutSeriesHeader,
            toggleView = binding.btnSeriesToggleAll
        )
    }

    fun bind(stored: StoredCategorySelection, fresh: CategoryGroups? = null) {
        val categories = resolveCategoriesForDisplay(stored, fresh)
        bind(categories, stored)
    }

    fun bindPreservingDraft(stored: StoredCategorySelection, fresh: CategoryGroups) {
        val draft = getStoredSelection()
        val merged = stored.copy(
            selection = draft.selection,
            displayOrder = draft.displayOrder,
            catalog = CategoryGroups(
                live = mergeCatalogItems(stored.catalog.live, fresh.live),
                vod = mergeCatalogItems(stored.catalog.vod, fresh.vod),
                series = mergeCatalogItems(stored.catalog.series, fresh.series)
            )
        )
        bind(merged, fresh)
    }

    fun getStoredSelection(): StoredCategorySelection {
        return StoredCategorySelection(
            selection = getSelection(),
            displayOrder = getDisplayOrder(),
            catalog = getCatalogFromAdapters()
        )
    }

    fun getSelection(): SelectedCategories {
        return SelectedCategories(
            live = liveState.selectedIdsInOrder(),
            vod = vodState.selectedIdsInOrder(),
            series = seriesState.selectedIdsInOrder()
        )
    }

    fun getDisplayOrder(): SelectedCategories {
        return SelectedCategories(
            live = liveState.orderedCategoryIds(),
            vod = vodState.orderedCategoryIds(),
            series = seriesState.orderedCategoryIds()
        )
    }

    fun getSelectedCount(): Int {
        val count = liveState.selectedIds.size + vodState.selectedIds.size + seriesState.selectedIds.size
        if (count > 0) return count
        return pendingSelectionCount ?: 0
    }

    private var pendingSelectionCount: Int? = null

    fun setPendingSelectionCount(count: Int?) {
        pendingSelectionCount = count
    }

    fun setOnSelectionChangedListener(listener: (() -> Unit)?) {
        onSelectionChanged = listener
    }

    private fun onLiveSelectionChanged(item: ReorderableCategoryItem) {
        liveState.applySelection(item.id, item.selected)
        renderToggleAll(liveState, liveAdapter, binding.btnLiveToggleAll)
        notifySelectionChanged()
    }

    private fun onVodSelectionChanged(item: ReorderableCategoryItem) {
        vodState.applySelection(item.id, item.selected)
        renderToggleAll(vodState, vodAdapter, binding.btnVodToggleAll)
        notifySelectionChanged()
    }

    private fun onSeriesSelectionChanged(item: ReorderableCategoryItem) {
        seriesState.applySelection(item.id, item.selected)
        renderToggleAll(seriesState, seriesAdapter, binding.btnSeriesToggleAll)
        notifySelectionChanged()
    }

    private fun onLiveOrderChanged() {
        liveState.syncOrderFrom(liveAdapter.currentItems())
        notifySelectionChanged()
    }

    private fun onVodOrderChanged() {
        vodState.syncOrderFrom(vodAdapter.currentItems())
        notifySelectionChanged()
    }

    private fun onSeriesOrderChanged() {
        seriesState.syncOrderFrom(seriesAdapter.currentItems())
        notifySelectionChanged()
    }

    private fun getCatalogFromAdapters(): CategoryGroups {
        return CategoryGroups(
            live = liveAdapter.currentItems().map { it.toPlaylistCategoryItem() },
            vod = vodAdapter.currentItems().map { it.toPlaylistCategoryItem() },
            series = seriesAdapter.currentItems().map { it.toPlaylistCategoryItem() }
        )
    }

    private fun ReorderableCategoryItem.toPlaylistCategoryItem(): PlaylistCategoryItem {
        return PlaylistCategoryItem(id = id, name = name.ifBlank { id })
    }

    private fun notifySelectionChanged() {
        onSelectionChanged?.invoke()
    }

    private fun bindSection(
        categories: List<PlaylistCategoryItem>,
        orderedIds: List<String>,
        selectedIds: List<String>,
        state: SectionState,
        adapter: ReorderableCategoryAdapter,
        listView: androidx.recyclerview.widget.RecyclerView,
        emptyView: View,
        headerView: View,
        toggleView: TextView
    ) {
        if (categories.isEmpty()) {
            headerView.visibility = GONE
            listView.visibility = GONE
            emptyView.visibility = VISIBLE
            state.reset()
            adapter.submitList(emptyList())
            return
        }

        val orderedCategories = orderCategoriesBySavedIds(categories, orderedIds)
            .ifEmpty { categories }
            .distinctBy { it.id }

        if (!state.userEdited) {
            state.initialize(orderedCategories, selectedIds, orderedIds)
        } else {
            state.mergeCategories(orderedCategories)
        }

        headerView.visibility = VISIBLE
        emptyView.visibility = GONE
        listView.visibility = VISIBLE
        adapter.submitList(state.toDisplayItems(orderedCategories)) {
            renderToggleAll(state, adapter, toggleView)
        }
    }

    private fun mergeCatalogItems(
        stored: List<PlaylistCategoryItem>,
        fresh: List<PlaylistCategoryItem>
    ): List<PlaylistCategoryItem> {
        if (fresh.isEmpty()) return stored
        if (stored.isEmpty()) return fresh
        val storedById = stored.associateBy { it.id }
        val mergedFresh = fresh.map { item ->
            storedById[item.id]?.copy(name = item.name.ifBlank { storedById[item.id]?.name.orEmpty() })
                ?: item
        }
        val knownIds = mergedFresh.map { it.id }.toSet()
        return mergedFresh + stored.filter { it.id !in knownIds }
    }

    private fun setupRecycler(
        recyclerView: androidx.recyclerview.widget.RecyclerView,
        adapter: ReorderableCategoryAdapter,
        onHelperCreated: (androidx.recyclerview.widget.ItemTouchHelper) -> Unit
    ) {
        recyclerView.layoutManager = LinearLayoutManager(context)
        recyclerView.adapter = adapter
        recyclerView.setHasFixedSize(false)
        recyclerView.isNestedScrollingEnabled = false
        recyclerView.itemAnimator = null
        recyclerView.setItemViewCacheSize(12)
        val helper = androidx.recyclerview.widget.ItemTouchHelper(CategoryDragCallback(adapter))
        helper.attachToRecyclerView(recyclerView)
        onHelperCreated(helper)
    }

    private fun startLiveDrag(holder: androidx.recyclerview.widget.RecyclerView.ViewHolder) {
        liveTouchHelper?.startDrag(holder)
    }

    private fun startVodDrag(holder: androidx.recyclerview.widget.RecyclerView.ViewHolder) {
        vodTouchHelper?.startDrag(holder)
    }

    private fun startSeriesDrag(holder: androidx.recyclerview.widget.RecyclerView.ViewHolder) {
        seriesTouchHelper?.startDrag(holder)
    }

    private class SectionState {
        val orderedIds = mutableListOf<String>()
        val selectedIds = linkedSetOf<String>()
        var userEdited = false

        fun reset() {
            orderedIds.clear()
            selectedIds.clear()
            userEdited = false
        }

        fun initialize(
            categories: List<PlaylistCategoryItem>,
            savedSelection: List<String>,
            savedOrder: List<String>
        ) {
            orderedIds.clear()
            orderedIds.addAll(
                orderCategoriesBySavedIds(categories, savedOrder)
                    .ifEmpty { categories }
                    .map { it.id }
            )
            this.selectedIds.clear()
            this.selectedIds.addAll(resolveInitialSelection(categories, savedSelection, savedOrder))
            userEdited = false
        }

        fun mergeCategories(categories: List<PlaylistCategoryItem>) {
            val knownIds = orderedIds.toSet()
            categories.map { it.id }.filter { it !in knownIds }.forEach { id ->
                orderedIds.add(id)
                selectedIds.add(id)
            }
            orderedIds.removeAll { id -> categories.none { it.id == id } }
            selectedIds.removeAll { id -> categories.none { it.id == id } }
        }

        fun applySelection(categoryId: String, selected: Boolean) {
            userEdited = true
            if (selected) {
                selectedIds.add(categoryId)
            } else {
                selectedIds.remove(categoryId)
            }
        }

        fun applySelectionToAll(categoryIds: List<String>, selected: Boolean) {
            userEdited = true
            if (selected) {
                selectedIds.addAll(categoryIds)
            } else {
                selectedIds.removeAll(categoryIds.toSet())
            }
        }

        fun syncOrderFrom(items: List<ReorderableCategoryItem>) {
            userEdited = true
            orderedIds.clear()
            orderedIds.addAll(items.map { it.id })
        }

        fun orderedCategoryIds(): List<String> = orderedIds.toList()

        fun selectedIdsInOrder(): List<String> = orderedIds.filter { it in selectedIds }

        fun toDisplayItems(categories: List<PlaylistCategoryItem>): List<ReorderableCategoryItem> {
            val byId = categories.associateBy { it.id }
            return orderedIds.mapNotNull { id ->
                byId[id]?.let { category ->
                    ReorderableCategoryItem(
                        id = category.id,
                        name = category.displayLabel(),
                        selected = id in selectedIds
                    )
                }
            }
        }

        private fun resolveInitialSelection(
            categories: List<PlaylistCategoryItem>,
            selectedIds: List<String>,
            savedOrder: List<String>
        ): Set<String> {
            val allIds = categories.map { it.id }
            return when {
                selectedIds.isNotEmpty() -> selectedIds.intersect(allIds.toSet())
                savedOrder.isEmpty() -> allIds.toSet()
                else -> emptySet()
            }
        }
    }
}
