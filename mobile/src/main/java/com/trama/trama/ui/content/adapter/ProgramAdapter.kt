package com.trama.trama.ui.content.adapter

import androidx.annotation.DrawableRes
import com.trama.trama.R
import com.trama.trama.ui.common.adapter.ExpandableScheduleAdapter
import com.trama.trama.ui.content.model.ProgramItem

class ProgramAdapter(
    items: MutableList<ProgramItem>,
    onRemoveItem: ((ProgramItem) -> Unit)? = null,
    onPlayItem: ((ProgramItem) -> Unit)? = null,
    programActions: ProgramItemActions? = null,
    @DrawableRes missingLogoRes: Int = R.drawable.ic_error
) : ExpandableScheduleAdapter(
    items,
    R.layout.item_programa,
    onRemoveItem,
    onPlayItem = onPlayItem,
    programActions = programActions,
    missingLogoRes = missingLogoRes
)
