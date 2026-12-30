package com.trama.trama.ui.components

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.trama.trama.R
import com.trama.trama.databinding.ViewAccordionSectionBinding

class AccordionSectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding: ViewAccordionSectionBinding =
        ViewAccordionSectionBinding.inflate(LayoutInflater.from(context), this)

    private var expanded = false
    private var summaryText: CharSequence? = null
    private var expansionListener: ((AccordionSectionView, Boolean) -> Unit)? = null

    init {
        orientation = VERTICAL
        val blockSpacing = resources.getDimensionPixelSize(R.dimen.accordion_block_spacing)
        setPadding(0, 0, 0, blockSpacing)
        binding.headerContainer.setOnClickListener { toggle() }
        binding.btnExpand.setOnClickListener { toggle() }
        updateExpandedStyle()
    }

    fun setTitle(title: String) {
        binding.tvTitle.text = title
    }

    fun setSummary(summary: CharSequence?) {
        summaryText = summary?.trim()?.takeIf { it.isNotEmpty() }
        binding.tvSummary.text = summaryText ?: ""
        updateSummaryVisibility()
    }

    fun setIcon(@DrawableRes iconRes: Int?) {
        if (iconRes == null) {
            binding.ivSectionIcon.visibility = GONE
        } else {
            binding.ivSectionIcon.setImageResource(iconRes)
            binding.ivSectionIcon.visibility = VISIBLE
        }
    }

    fun setExpansionListener(listener: ((AccordionSectionView, Boolean) -> Unit)?) {
        expansionListener = listener
    }

    fun setExpanded(value: Boolean) {
        if (expanded == value) return
        expanded = value
        binding.contentWrapper.visibility = if (expanded) VISIBLE else GONE
        binding.btnExpand.setImageResource(
            if (expanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down
        )
        updateExpandedStyle()
    }

    fun isExpanded(): Boolean = expanded

    fun setContentView(view: View) {
        binding.contentContainer.removeAllViews()
        binding.contentContainer.addView(view)
    }

    fun contentContainer(): LinearLayout = binding.contentContainer

    private fun toggle() {
        val willExpand = !expanded
        if (willExpand) {
            expansionListener?.invoke(this, true)
        }
        setExpanded(willExpand)
    }

    private fun updateExpandedStyle() {
        val outValue = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
        binding.headerContainer.background = ContextCompat.getDrawable(context, outValue.resourceId)
        binding.tvTitle.setTextColor(
            ContextCompat.getColor(
                context,
                if (expanded) R.color.clr_primary else R.color.text_light
            )
        )
        updateSummaryVisibility()
    }

    private fun updateSummaryVisibility() {
        binding.tvSummary.visibility =
            if (!expanded && !summaryText.isNullOrEmpty()) VISIBLE else GONE
    }
}

class AccordionSectionGroup {

    private val sections = mutableListOf<AccordionSectionView>()

    fun register(
        section: AccordionSectionView,
        onExpanded: ((AccordionSectionView) -> Unit)? = null
    ) {
        sections.add(section)
        section.setExpansionListener { source, expanding ->
            if (expanding) {
                onExpanded?.invoke(source)
                sections.filter { it !== source && it.isExpanded() }
                    .forEach { it.setExpanded(false) }
            }
        }
    }
}
