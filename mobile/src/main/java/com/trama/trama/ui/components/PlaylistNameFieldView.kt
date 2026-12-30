package com.trama.trama.ui.components

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import com.trama.trama.R
import com.trama.trama.databinding.ViewPlaylistNameFieldBinding

class PlaylistNameFieldView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding: ViewPlaylistNameFieldBinding =
        ViewPlaylistNameFieldBinding.inflate(LayoutInflater.from(context), this, true)

    init {
        orientation = VERTICAL
    }

    fun getName(): String = binding.etPlaylistName.text.toString().trim()

    fun setName(name: String) {
        binding.etPlaylistName.setText(name)
        clearError()
    }

    /** [isNameTaken] solo se consulta si el nombre no está vacío -- p. ej. una comprobación de
     * duplicados contra Room (ver PlaylistRepository.isNameTaken). Sin argumento, se comporta
     * como antes (solo comprueba que no esté vacío). */
    suspend fun validate(isNameTaken: suspend (String) -> Boolean = { false }): Boolean {
        clearError()
        val name = getName()
        if (name.isEmpty()) {
            showError(R.string.form_error_name_required)
            return false
        }
        if (isNameTaken(name)) {
            showError(R.string.form_error_name_duplicate)
            return false
        }
        return true
    }

    fun clearError() {
        binding.tvNameError.visibility = GONE
    }

    fun hideFieldLabel() {
        binding.tvNameLabel.visibility = GONE
    }

    fun setOnChangedListener(listener: (() -> Unit)?) {
        binding.etPlaylistName.doAfterTextChanged {
            listener?.invoke()
        }
    }

    private fun showError(resId: Int) {
        binding.tvNameError.setText(resId)
        binding.tvNameError.visibility = VISIBLE
    }
}
