package com.trama.trama.ui.content.adapter

import com.trama.trama.R
import com.trama.trama.ui.common.adapter.ExpandableScheduleAdapter
import com.trama.trama.ui.content.model.RecordingItem

class RecordingAdapter(
    items: MutableList<RecordingItem>,
    onPlayItem: ((RecordingItem) -> Unit)? = null,
    onRemoveItem: ((RecordingItem) -> Unit)? = null,
    onStopRecording: ((RecordingItem) -> Unit)? = null
) : ExpandableScheduleAdapter(
    items = items,
    itemLayoutRes = R.layout.item_recording,
    onRemoveItem = onRemoveItem,
    onPlayItem = onPlayItem,
    onStopRecording = onStopRecording
)
