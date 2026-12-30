package com.trama.trama.ui.components

import android.content.Context
import android.text.Editable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.LinearLayout
import androidx.core.net.toUri
import androidx.core.widget.doAfterTextChanged
import com.trama.trama.R
import com.trama.trama.data.analysis.M3ULoader
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.databinding.ViewPlaylistFormBinding
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.core.util.PlaylistUrlHelper

class PlaylistFormView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding: ViewPlaylistFormBinding =
        ViewPlaylistFormBinding.inflate(LayoutInflater.from(context), this, true)

    private var currentType: PlaylistType = PlaylistType.XTREAM
    private var embeddedInAccordion = false
    private var showM3uEpgField = true
    private var onFieldsChangedListener: (() -> Unit)? = null
    private val m3uLoader = M3ULoader()

    fun getType(): PlaylistType = currentType

    init {
        orientation = VERTICAL
        setupFormatSpinner()
        attachFieldListeners()
    }

    private fun setupFormatSpinner() {
        val items = OutputFormat.entries.map(::outputFormatLabel)
        SpinnerHelper.setItems(
            context,
            binding.spOutputFormat,
            items,
            SpinnerHelper.Theme.DARK
        )
    }

    private fun outputFormatLabel(format: OutputFormat): String = when (format) {
        OutputFormat.TS -> context.getString(R.string.form_output_ts)
        OutputFormat.TS_LIVE -> context.getString(R.string.form_output_ts_live)
        OutputFormat.M3U8 -> context.getString(R.string.form_output_m3u8)
    }

    fun setOnFieldsChangedListener(listener: (() -> Unit)?) {
        onFieldsChangedListener = listener
    }

    fun getConnectionSummary(): String {
        val separator = context.getString(R.string.form_summary_separator)
        val contentTypes = buildList {
            if (binding.cbIncludeTv.isChecked) {
                add(context.getString(R.string.form_summary_tv))
            }
            if (binding.cbIncludeVod.isChecked) {
                add(context.getString(R.string.form_summary_vod))
            }
        }.joinToString(separator)

        return if (currentType == PlaylistType.XTREAM) {
            val url = binding.etXtreamUrl.text.toString().trim()
            val user = binding.etXtreamUsername.text.toString().trim()
            when {
                url.isEmpty() && user.isEmpty() -> context.getString(R.string.editor_summary_empty)
                url.isNotEmpty() -> {
                    val host = formatUrlHost(url)
                    listOfNotNull(host, contentTypes.ifEmpty { null }, user.ifEmpty { null })
                        .joinToString(separator)
                }
                else -> user
            }
        } else {
            val url = binding.etM3uUrl.text.toString().trim()
            if (url.isEmpty()) {
                context.getString(R.string.editor_summary_empty)
            } else {
                val display = truncate(url)
                if (contentTypes.isEmpty()) display else "$display$separator$contentTypes"
            }
        }
    }

    private fun attachFieldListeners() {
        val textWatcher = { _: Editable? -> notifyFieldsChanged() }
        binding.etXtreamUrl.doAfterTextChanged(textWatcher)
        binding.etXtreamUsername.doAfterTextChanged(textWatcher)
        binding.etXtreamPassword.doAfterTextChanged(textWatcher)
        binding.etM3uUrl.doAfterTextChanged(textWatcher)
        binding.etM3uEpg.doAfterTextChanged(textWatcher)
        binding.cbIncludeTv.setOnCheckedChangeListener { _, _ -> notifyFieldsChanged() }
        binding.cbIncludeVod.setOnCheckedChangeListener { _, _ -> notifyFieldsChanged() }
        binding.spOutputFormat.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) = notifyFieldsChanged()

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun notifyFieldsChanged() {
        onFieldsChangedListener?.invoke()
    }

    private fun formatUrlHost(raw: String): String {
        val normalized = if (raw.contains(SCHEME_SEPARATOR)) raw else "$HTTP_SCHEME$raw"
        return normalized.toUri().host ?: truncate(raw)
    }

    private fun truncate(text: String): String {
        if (text.length <= SUMMARY_MAX_LENGTH) return text
        return text.take(SUMMARY_MAX_LENGTH - 1) + context.getString(R.string.form_text_ellipsis)
    }

    fun setEmbeddedInAccordion(enabled: Boolean) {
        embeddedInAccordion = enabled
        val sectionVisibility = if (enabled) GONE else VISIBLE
        binding.tvXtreamSectionTitle.visibility = sectionVisibility
        binding.tvM3uSectionTitle.visibility = sectionVisibility
        binding.tvOptionsSectionTitle.visibility = sectionVisibility
        updateEpgFieldVisibility()
        if (enabled) {
            binding.layoutXtream.background = null
            binding.layoutM3u.background = null
            binding.layoutOptionsSection.background = null
            binding.layoutOptionsSection.setPadding(0, 0, 0, 0)
        }
    }

    private fun updateEpgFieldVisibility() {
        binding.layoutM3uEpg.visibility = if (
            !embeddedInAccordion &&
            showM3uEpgField &&
            currentType == PlaylistType.M3U
        ) {
            VISIBLE
        } else {
            GONE
        }
    }

    fun setType(type: PlaylistType) {
        currentType = type
        clearError()
        if (type == PlaylistType.XTREAM) {
            binding.layoutXtream.visibility = VISIBLE
            binding.layoutM3u.visibility = GONE
            binding.layoutOutputFormat.visibility = VISIBLE
        } else {
            binding.layoutXtream.visibility = GONE
            binding.layoutM3u.visibility = VISIBLE
            binding.layoutOutputFormat.visibility = GONE
        }
        updateEpgFieldVisibility()
    }

    fun populate(playlist: PlaylistEntity) {
        setType(playlist.type)
        binding.cbIncludeTv.isChecked = playlist.includeTv
        binding.cbIncludeVod.isChecked = playlist.includeVod

        if (playlist.type == PlaylistType.XTREAM) {
            binding.etXtreamUrl.setText(playlist.serverUrl)
            binding.etXtreamUsername.setText(playlist.username)
            binding.etXtreamPassword.setText(playlist.password)
            val formatPos = OutputFormat.entries.indexOf(playlist.outputFormat)
            if (formatPos >= 0) binding.spOutputFormat.setSelection(formatPos)
        } else {
            binding.etM3uUrl.setText(playlist.m3uUrl)
        }
    }

    fun setEpgUrl(url: String?) {
        binding.etM3uEpg.setText(url.orEmpty())
    }

    fun getM3uEpgUrl(): String? {
        if (currentType != PlaylistType.M3U) return null
        val raw = binding.etM3uEpg.text.toString().trim()
        if (raw.isEmpty()) return null
        return PlaylistUrlHelper.normalizeHttpUrl(raw)
    }

    fun validate(): Boolean {
        clearError()

        if (currentType == PlaylistType.XTREAM) {
            val url = binding.etXtreamUrl.text.toString().trim()
            val user = binding.etXtreamUsername.text.toString().trim()
            val pass = binding.etXtreamPassword.text.toString().trim()

            if (url.isEmpty() || user.isEmpty() || pass.isEmpty()) {
                showError(R.string.form_error_xtream_incomplete)
                return false
            }
            if (!PlaylistUrlHelper.isValidServerUrl(url)) {
                showError(R.string.form_error_invalid_url)
                return false
            }
        } else {
            val url = binding.etM3uUrl.text.toString().trim()
            if (url.isEmpty()) {
                showError(R.string.form_error_m3u_required)
                return false
            }
            if (!PlaylistUrlHelper.isValidM3uSource(url)) {
                showError(R.string.form_error_invalid_url)
                return false
            }
            if (!embeddedInAccordion && showM3uEpgField) {
                val epgUrl = binding.etM3uEpg.text.toString().trim()
                if (!PlaylistUrlHelper.isValidOptionalUrl(epgUrl)) {
                    showError(R.string.form_error_invalid_epg_url)
                    return false
                }
            }
        }
        return true
    }

    suspend fun validateIncludingM3uHeader(): Boolean {
        if (!validate()) return false
        if (currentType != PlaylistType.M3U) return true

        val url = binding.etM3uUrl.text.toString().trim()
        return try {
            m3uLoader.validateHeader(url)
            true
        } catch (e: M3ULoader.M3ULoadException) {
            showErrorMessage(
                e.message ?: context.getString(R.string.form_error_invalid_m3u)
            )
            false
        } catch (_: Exception) {
            showError(R.string.form_error_invalid_m3u)
            false
        }
    }

    fun clearError() {
        binding.tvError.visibility = GONE
    }

    private fun showError(messageResId: Int) {
        binding.tvError.setText(messageResId)
        binding.tvError.visibility = VISIBLE
    }

    private fun showErrorMessage(message: String) {
        binding.tvError.text = message
        binding.tvError.visibility = VISIBLE
    }

    fun getPlaylist(name: String, existingId: Long? = null): PlaylistEntity {
        val includeTv = binding.cbIncludeTv.isChecked
        val includeVod = binding.cbIncludeVod.isChecked

        return if (currentType == PlaylistType.XTREAM) {
            PlaylistEntity(
                id = existingId ?: 0L,
                name = name,
                type = PlaylistType.XTREAM,
                serverUrl = PlaylistUrlHelper.normalizeHttpUrl(
                    binding.etXtreamUrl.text.toString()
                ),
                username = binding.etXtreamUsername.text.toString().trim(),
                password = binding.etXtreamPassword.text.toString().trim(),
                outputFormat = OutputFormat.entries[binding.spOutputFormat.selectedItemPosition],
                includeTv = includeTv,
                includeVod = includeVod,
                createdAt = System.currentTimeMillis(),
                logoPriority = LogoPriority.PLAYLIST_FIRST,
                catchupType = CatchupType.NONE
            )
        } else {
            PlaylistEntity(
                id = existingId ?: 0L,
                name = name,
                type = PlaylistType.M3U,
                m3uUrl = normalizeM3uSource(binding.etM3uUrl.text.toString()),
                epgUrl = null,
                includeTv = includeTv,
                includeVod = includeVod,
                createdAt = System.currentTimeMillis(),
                logoPriority = LogoPriority.PLAYLIST_FIRST,
                catchupType = CatchupType.NONE
            )
        }
    }

    private fun normalizeM3uSource(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith(FILE_SCHEME, ignoreCase = true) || trimmed.startsWith(LOCAL_PATH_PREFIX)) {
            return trimmed
        }
        return PlaylistUrlHelper.normalizeHttpUrl(trimmed)
    }

    companion object {
        private const val SUMMARY_MAX_LENGTH = 42
        private const val SCHEME_SEPARATOR = "://"
        private const val HTTP_SCHEME = "http://"
        private const val FILE_SCHEME = "file://"
        private const val LOCAL_PATH_PREFIX = "/"
    }
}
