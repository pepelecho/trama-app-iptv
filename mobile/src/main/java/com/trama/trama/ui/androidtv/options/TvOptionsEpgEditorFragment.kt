package com.trama.trama.ui.androidtv.options

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.core.util.PlaylistUrlHelper
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgLoadException
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.repository.EpgSourceRepository
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.settings.EpgCacheRetentionOptions
import com.trama.trama.ui.fragments.settings.EpgTimeShiftOptions
import com.trama.trama.ui.fragments.settings.EpgUpdateIntervalOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Editor EPG TV: hijo de [TvOptionsPlaylistEditorFragment].
 * Persistencia vía [EpgSourceRepository] (misma lógica que el editor móvil).
 */
class TvOptionsEpgEditorFragment : Fragment() {

    private var playlistId: Long = 0L
    private var sourceId: Long = 0L
    private lateinit var epgRepository: EpgSourceRepository
    private lateinit var rows: LinearLayout

    private var existingSource: EpgSourceEntity? = null
    private var saving = false

    private var nameRow: View? = null
    private var urlRow: View? = null
    private var enabledToggle: TvOptionsToggleHandle? = null
    private var enabledDraft: Boolean = true
    private var intervalRow: View? = null
    private var retentionRow: View? = null
    private var timeshiftRow: View? = null
    private var errorView: TextView? = null
    private var footerView: View? = null
    private var cancelBtn: View? = null
    private var deleteBtn: View? = null
    private var saveBtn: View? = null

    private var updateIntervalHours: Int? = EpgSourceEntity.DEFAULT_UPDATE_INTERVAL_HOURS
    private var cacheRetentionHours: Int = EpgSourceEntity.DEFAULT_CACHE_RETENTION_HOURS
    private var timeShiftMinutes: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playlistId = requireArguments().getLong(ARG_PLAYLIST_ID)
        sourceId = requireArguments().getLong(ARG_SOURCE_ID)
        epgRepository = requireAppContainer().epgSourceRepository
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_tv_options_epg_editor, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        rows = view.findViewById(R.id.tvOptionsEpgEditorRows)
        if (sourceId != 0L) {
            viewLifecycleOwner.lifecycleScope.launch {
                existingSource = withContext(Dispatchers.IO) {
                    epgRepository.getSourceById(sourceId)
                }
                if (!isAdded) return@launch
                val source = existingSource
                if (source == null) {
                    closeChild()
                    return@launch
                }
                updateIntervalHours = source.updateIntervalHours
                cacheRetentionHours = source.cacheRetentionHours
                timeShiftMinutes = source.timeShift
                enabledDraft = source.enabled
                buildForm(source.name, source.url)
            }
        } else {
            updateIntervalHours = EpgUpdateIntervalOptions.hoursAt(EpgUpdateIntervalOptions.defaultIndex())
            cacheRetentionHours = EpgCacheRetentionOptions.hoursAt(EpgCacheRetentionOptions.defaultIndex())
            timeShiftMinutes = EpgTimeShiftOptions.minutesAt(EpgTimeShiftOptions.defaultIndex())
            buildForm("", "")
        }
    }

    fun onHostBack(): Boolean {
        if (exitEditingTextIfNeeded()) return true
        if (saving) return true
        closeChild()
        return true
    }

    private fun buildForm(name: String, url: String) {
        rows.removeAllViews()
        val ctx = requireContext()
        rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.tv_options_epg_editor_title)))

        nameRow = TvOptionsRows.fieldRow(
            parent = rows,
            label = ctx.getString(R.string.editor_epg_name),
            initialValue = name,
            hint = ctx.getString(R.string.editor_epg_name_hint)
        )
        urlRow = TvOptionsRows.fieldRow(
            parent = rows,
            label = ctx.getString(R.string.editor_epg_url),
            initialValue = url,
            hint = ctx.getString(R.string.form_xtream_url_hint)
        )
        rows.addView(nameRow)
        rows.addView(urlRow)

        // Encendido/apagado de la fuente (misma mecánica on/off que las listas en TV). El campo
        // `enabled` ya se respeta en toda la carga de EPG (resolver, preload, update policy...).
        enabledToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.editor_epg_enabled),
            initiallyOn = enabledDraft,
            onToggle = { enabledDraft = it }
        )
        rows.addView(enabledToggle!!.view)

        intervalRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.editor_epg_update_interval),
            trailing = intervalLabel(),
            showChevron = true,
            onActivate = { pickInterval() }
        )
        retentionRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.editor_epg_cache_retention),
            trailing = retentionLabel(),
            showChevron = true,
            onActivate = { pickRetention() }
        )
        timeshiftRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.editor_epg_timeshift),
            trailing = timeshiftLabel(),
            showChevron = true,
            onActivate = { pickTimeshift() }
        )
        rows.addView(intervalRow)
        rows.addView(retentionRow)
        rows.addView(timeshiftRow)

        errorView = TextView(ctx).apply {
            setTextColor(0xFFFF8A80.toInt())
            textSize = 14f
            isVisible = false
            setPadding(8, 8, 8, 16)
        }
        rows.addView(errorView)

        val footer = layoutInflater.inflate(R.layout.item_tv_options_footer_actions, rows, false)
        footerView = footer
        cancelBtn = footer.findViewById(R.id.btnTvOptionsCancel)
        deleteBtn = footer.findViewById(R.id.btnTvOptionsDelete)
        saveBtn = footer.findViewById(R.id.btnTvOptionsSave)
        deleteBtn?.isVisible = sourceId != 0L
        TvOptionsRows.wireActivate(cancelBtn!!) { closeChild() }
        TvOptionsRows.wireActivate(deleteBtn!!) { confirmDelete() }
        TvOptionsRows.wireActivate(saveBtn!!) { saveSource() }
        rows.addView(footer)

        bindForm()
    }

    /** Cablea el formulario EPG por el camino único de foco ([TvOptionsFocus.bind]). Se construye
     *  una sola vez (sin re-render reactivo) → política ENTER. */
    private fun bindForm() {
        val focusables = mutableListOf<View>()
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (child === footerView) {
                // Solo "Guardar" entra en la columna ↑/↓; Cancelar/Eliminar = hermanos ←/→.
                saveBtn?.takeIf { it.isVisible && it.isFocusable }?.let { focusables.add(it) }
            } else if (child.isFocusable && child.isVisible) {
                focusables.add(child)
            }
        }
        val siblings = saveBtn?.let { save ->
            mapOf(save to listOfNotNull(cancelBtn, deleteBtn).filter { it.isVisible && it.isFocusable })
        }.orEmpty()
        TvOptionsFocus.bind(
            container = rows,
            items = focusables,
            memo = null,
            policy = TvOptionsFocus.FocusPolicy.ENTER,
            onExitUp = { (parentFragment as? TvOptionsPlaylistEditorFragment)?.focusBreadcrumb() },
            siblings = siblings
        )
    }

    private fun pickInterval() {
        val labels = EpgUpdateIntervalOptions.labels(requireContext())
        TvSettingsChoiceDialog.show(
            requireContext(),
            getString(R.string.editor_epg_update_interval),
            labels
        ) { i ->
            updateIntervalHours = EpgUpdateIntervalOptions.hoursAt(i)
            intervalRow?.let { TvOptionsRows.updateTrailing(it, labels[i]) }
        }
    }

    private fun pickRetention() {
        val labels = EpgCacheRetentionOptions.labels(requireContext())
        TvSettingsChoiceDialog.show(
            requireContext(),
            getString(R.string.editor_epg_cache_retention),
            labels
        ) { i ->
            cacheRetentionHours = EpgCacheRetentionOptions.hoursAt(i)
            retentionRow?.let { TvOptionsRows.updateTrailing(it, labels[i]) }
        }
    }

    private fun pickTimeshift() {
        val labels = EpgTimeShiftOptions.labels(requireContext())
        TvSettingsChoiceDialog.show(
            requireContext(),
            getString(R.string.editor_epg_timeshift),
            labels
        ) { i ->
            timeShiftMinutes = EpgTimeShiftOptions.minutesAt(i)
            timeshiftRow?.let { TvOptionsRows.updateTrailing(it, labels[i]) }
        }
    }

    private fun intervalLabel(): String {
        val labels = EpgUpdateIntervalOptions.labels(requireContext())
        return labels[EpgUpdateIntervalOptions.indexOf(updateIntervalHours)]
    }

    private fun retentionLabel(): String {
        val labels = EpgCacheRetentionOptions.labels(requireContext())
        return labels[EpgCacheRetentionOptions.indexOf(cacheRetentionHours)]
    }

    private fun timeshiftLabel(): String {
        val labels = EpgTimeShiftOptions.labels(requireContext())
        return labels[EpgTimeShiftOptions.indexOf(timeShiftMinutes)]
    }

    private fun saveSource() {
        if (saving) return
        val name = nameRow?.let { TvOptionsRows.fieldValue(it) }.orEmpty().trim()
        val url = urlRow?.let { TvOptionsRows.fieldValue(it) }.orEmpty().trim()
        enabledToggle?.let { enabledDraft = it.isChecked() }
        hideError()
        if (name.isEmpty()) {
            showError(getString(R.string.editor_epg_name_required))
            nameRow?.requestFocus()
            return
        }
        if (!PlaylistUrlHelper.isValidServerUrl(url)) {
            showError(getString(R.string.urlIncorrecta))
            urlRow?.requestFocus()
            return
        }

        saving = true
        setFooterEnabled(false)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val normalizedUrl = PlaylistUrlHelper.normalizeHttpUrl(url)
                val container = requireAppContainer()
                val playlist = withContext(Dispatchers.IO) {
                    container.playlistRepository.getPlaylistById(playlistId)
                }
                val shouldValidate = sourceId == 0L || existingSource?.url != normalizedUrl
                if (shouldValidate) {
                    withContext(Dispatchers.IO) {
                        epgRepository.loadXmlTvDocument(normalizedUrl, playlist?.userAgent)
                    }
                }
                val savedId = withContext(Dispatchers.IO) {
                    if (sourceId == 0L) {
                        val position = epgRepository.getNextPosition(playlistId)
                        epgRepository.insert(
                            EpgSourceEntity(
                                playlistId = playlistId,
                                name = name,
                                url = normalizedUrl,
                                enabled = enabledDraft,
                                timeShift = timeShiftMinutes,
                                cacheRetentionHours = cacheRetentionHours,
                                updateIntervalHours = updateIntervalHours,
                                position = position,
                                isDefault = position == 0
                            )
                        )
                    } else {
                        val existing = existingSource ?: return@withContext null
                        if (existing.url != normalizedUrl ||
                            existing.cacheRetentionHours != cacheRetentionHours ||
                            existing.updateIntervalHours != updateIntervalHours ||
                            existing.enabled != enabledDraft
                        ) {
                            container.tvEpgService.invalidateSource(existing.id, playlistId)
                        }
                        epgRepository.update(
                            existing.copy(
                                name = name,
                                url = normalizedUrl,
                                enabled = enabledDraft,
                                timeShift = timeShiftMinutes,
                                cacheRetentionHours = cacheRetentionHours,
                                updateIntervalHours = updateIntervalHours
                            )
                        )
                        existing.id
                    }
                } ?: run {
                    saving = false
                    setFooterEnabled(true)
                    return@launch
                }

                container.playlistCatalogInvalidator.invalidateAll()
                container.scheduleEpgSourcePreload(savedId, playlist?.userAgent)
                Toast.makeText(requireContext(), R.string.wizard_saved, Toast.LENGTH_SHORT).show()
                closeChild()
            } catch (e: EpgLoadException) {
                TramaLog.e(TAG, "Error al validar fuente EPG", e)
                saving = false
                setFooterEnabled(true)
                showError(e.message ?: getString(R.string.wizard_generic_error))
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al guardar fuente EPG", e)
                saving = false
                setFooterEnabled(true)
                showError(getString(R.string.wizard_generic_error))
            }
        }
    }

    private fun confirmDelete() {
        val source = existingSource ?: return
        TvOptionsConfirmDialog.show(
            context = requireContext(),
            title = getString(R.string.editor_epg_delete_title),
            message = getString(R.string.editor_epg_delete_message),
            negativeLabel = getString(R.string.tv_options_lists_cancel),
            positiveLabel = getString(R.string.wizard_delete),
            onPositive = {
                viewLifecycleOwner.lifecycleScope.launch {
                    val container = requireAppContainer()
                    withContext(Dispatchers.IO) {
                        container.tvEpgService.invalidateSource(source.id, source.playlistId)
                        epgRepository.delete(source)
                    }
                    if (!isAdded) return@launch
                    container.playlistCatalogInvalidator.invalidateAll()
                    Toast.makeText(requireContext(), R.string.wizard_deleted, Toast.LENGTH_SHORT).show()
                    closeChild()
                }
            }
        )
    }

    private fun setFooterEnabled(enabled: Boolean) {
        cancelBtn?.isEnabled = enabled
        deleteBtn?.isEnabled = enabled
        saveBtn?.isEnabled = enabled
    }

    private fun showError(message: String) {
        errorView?.text = message
        errorView?.isVisible = true
    }

    private fun hideError() {
        errorView?.isVisible = false
    }

    private fun closeChild() {
        parentFragmentManager.popBackStack()
    }

    private fun exitEditingTextIfNeeded(): Boolean {
        val focused = activity?.currentFocus
        if (focused is EditText && focused.isCursorVisible) {
            val row = focused.parent as? View
            TvOptionsFocus.exitEditMode(focused)
            row?.requestFocus()
            return true
        }
        return false
    }

    companion object {
        private const val TAG = "TvOptionsEpgEditor"
        private const val ARG_PLAYLIST_ID = "playlist_id"
        private const val ARG_SOURCE_ID = "source_id"

        fun newInstance(playlistId: Long, sourceId: Long = 0L) = TvOptionsEpgEditorFragment().apply {
            arguments = Bundle().apply {
                putLong(ARG_PLAYLIST_ID, playlistId)
                putLong(ARG_SOURCE_ID, sourceId)
            }
        }
    }
}
