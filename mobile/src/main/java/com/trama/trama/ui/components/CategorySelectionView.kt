package com.trama.trama.ui.components

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.CheckBox
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale
import com.trama.trama.data.model.playlists.CategoryGroups
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.SelectedCategories
import com.trama.trama.databinding.ViewCategorySelectionBinding

class CategorySelectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding: ViewCategorySelectionBinding =
        ViewCategorySelectionBinding.inflate(LayoutInflater.from(context), this)

    private val liveChecks = linkedMapOf<String, CheckBox>()
    private val vodChecks = linkedMapOf<String, CheckBox>()
    private val seriesChecks = linkedMapOf<String, CheckBox>()

    /** Solo Android TV: acordeón navegable con mando en lugar de las tres listas de casillas. */
    private val tvAccordion: TvCategoryAccordion?

    init {
        orientation = VERTICAL
        tvAccordion = if (AppLocale.isTelevision(context)) {
            // Las vistas de móvil (títulos, listas de casillas) no se usan en TV.
            for (index in 0 until childCount) getChildAt(index).visibility = GONE
            TvCategoryAccordion(this)
        } else {
            null
        }
    }

    fun bind(groups: CategoryGroups, selection: SelectedCategories) {
        if (tvAccordion != null) {
            tvAccordion.bind(groups, selection)
            return
        }
        bindSection(
            container = binding.layoutLiveCategories,
            emptyView = binding.tvLiveEmpty,
            toggleAllView = binding.btnLiveToggleAll,
            categories = groups.live,
            selectedIds = selection.live.toSet(),
            target = liveChecks
        )
        bindSection(
            container = binding.layoutVodCategories,
            emptyView = binding.tvVodEmpty,
            toggleAllView = binding.btnVodToggleAll,
            categories = groups.vod,
            selectedIds = selection.vod.toSet(),
            target = vodChecks
        )
        bindSection(
            container = binding.layoutSeriesCategories,
            emptyView = binding.tvSeriesEmpty,
            toggleAllView = binding.btnSeriesToggleAll,
            categories = groups.series,
            selectedIds = selection.series.toSet(),
            target = seriesChecks
        )
    }

    fun getSelection(): SelectedCategories {
        tvAccordion?.let { return it.selection() }
        return SelectedCategories(
            live = selectedIds(liveChecks),
            vod = selectedIds(vodChecks),
            series = selectedIds(seriesChecks)
        )
    }

    private fun bindSection(
        container: LinearLayout,
        emptyView: android.widget.TextView,
        toggleAllView: android.widget.TextView,
        categories: List<PlaylistCategoryItem>,
        selectedIds: Set<String>,
        target: LinkedHashMap<String, CheckBox>
    ) {
        container.removeAllViews()
        target.clear()

        if (categories.isEmpty()) {
            emptyView.visibility = VISIBLE
            container.visibility = GONE
            toggleAllView.visibility = GONE
            toggleAllView.setOnClickListener(null)
            return
        }

        emptyView.visibility = GONE
        container.visibility = VISIBLE

        // "Seleccionar todo / Deseleccionar todo": si queda alguna casilla sin marcar, marca
        // todas; si ya están todas marcadas, las desmarca. El texto refleja siempre la acción
        // que va a hacer y se actualiza también al tocar casillas sueltas.
        fun renderToggleAll() {
            val allChecked = target.values.all { it.isChecked }
            toggleAllView.setText(
                if (allChecked) R.string.category_deselect_all else R.string.category_select_all
            )
        }
        toggleAllView.visibility = VISIBLE
        toggleAllView.setOnClickListener {
            val selectAll = target.values.any { !it.isChecked }
            target.values.forEach { it.isChecked = selectAll }
            renderToggleAll()
        }

        categories.forEach { category ->
            val verticalPadding = resources.getDimensionPixelSize(R.dimen.category_selector_padding_vertical)
            val horizontalPadding = resources.getDimensionPixelSize(R.dimen.category_selector_padding_horizontal)
            val checkBox = CheckBox(context).apply {
                text = category.name
                isChecked = category.id in selectedIds
                setTextColor(ContextCompat.getColor(context, R.color.text_light))
                buttonTintList = ContextCompat.getColorStateList(context, R.color.clr_primary)
                tag = category.id
                setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    resources.getDimension(R.dimen.category_selector_text_size)
                )
                minimumHeight = resources.getDimensionPixelSize(R.dimen.category_selector_min_height)
                setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
                setOnCheckedChangeListener { _, _ -> renderToggleAll() }
            }
            target[category.id] = checkBox
            container.addView(checkBox)
        }
        renderToggleAll()
    }

    private fun selectedIds(checks: Map<String, CheckBox>): List<String> {
        return checks.filterValues { it.isChecked }.keys.toList()
    }
}
