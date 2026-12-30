package com.trama.trama.ui.components

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.trama.trama.R
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.databinding.ViewPlaylistTypeSelectorBinding

class PlaylistTypeSelectorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding = ViewPlaylistTypeSelectorBinding.inflate(
        LayoutInflater.from(context),
        this
    )

    var selectedType: PlaylistType = PlaylistType.XTREAM
        private set

    var onTypeSelected: ((PlaylistType) -> Unit)? = null

    init {
        orientation = VERTICAL
        binding.btnXtream.setOnClickListener { selectType(PlaylistType.XTREAM) }
        binding.btnM3u.setOnClickListener { selectType(PlaylistType.M3U) }
        updateSelectionColors()
    }

    private fun selectType(type: PlaylistType) {
        selectedType = type
        updateSelectionColors()
        onTypeSelected?.invoke(type)
    }

    private fun updateSelectionColors() {
        binding.btnXtream.setBackgroundColor(
            selectionColor(selectedType == PlaylistType.XTREAM)
        )
        binding.btnM3u.setBackgroundColor(
            selectionColor(selectedType == PlaylistType.M3U)
        )
    }

    private fun selectionColor(isSelected: Boolean): Int {
        val colorRes = if (isSelected) R.color.btn_selected else R.color.btn_non_selected
        return ContextCompat.getColor(context, colorRes)
    }
}
