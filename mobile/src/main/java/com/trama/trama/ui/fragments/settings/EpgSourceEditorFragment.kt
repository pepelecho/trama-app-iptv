package com.trama.trama.ui.fragments.settings

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.repository.EpgSourceRepository
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.databinding.FragmentEpgSourceEditorBinding
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.fragments.SettingsFragment
import com.trama.trama.core.util.PlaylistUrlHelper
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgLoadException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EpgSourceEditorFragment :
    BaseFragment<FragmentEpgSourceEditorBinding>(FragmentEpgSourceEditorBinding::inflate) {

    private lateinit var epgRepository: EpgSourceRepository
    private lateinit var playlistRepository: PlaylistRepository
    private var playlistId: Long = 0L
    private var sourceId: Long = 0L
    private var existingSource: EpgSourceEntity? = null
    private var isSaving = false

    private val backPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (!isSaving) navigateBack()
        }
    }

    companion object {
        private const val ARG_PLAYLIST_ID = "playlist_id"
        private const val ARG_SOURCE_ID = "source_id"

        fun newInstance(playlistId: Long, sourceId: Long = 0L) = EpgSourceEditorFragment().apply {
            arguments = Bundle().apply {
                putLong(ARG_PLAYLIST_ID, playlistId)
                putLong(ARG_SOURCE_ID, sourceId)
            }
        }
    }

    override fun initComponents() {
        playlistId = requireArguments().getLong(ARG_PLAYLIST_ID)
        sourceId = requireArguments().getLong(ARG_SOURCE_ID)
        val container = requireAppContainer()
        epgRepository = container.epgSourceRepository
        playlistRepository = container.playlistRepository
    }

    override fun initUi() {
        setupSpinners()
        updateDeleteActionVisibility()
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)
        if (sourceId != 0L) {
            loadSource()
        } else {
            binding.spEpgCacheRetention.setSelection(EpgCacheRetentionOptions.defaultIndex())
            binding.spEpgTimeShift.setSelection(EpgTimeShiftOptions.defaultIndex())
            binding.spEpgUpdateInterval.setSelection(EpgUpdateIntervalOptions.defaultIndex())
        }
    }

    override fun initListeners() {
        binding.btnSave.setOnClickListener { saveSource() }
        binding.tvDelete.setOnClickListener { confirmDelete() }
    }

    private fun settingsOverlayManager(): FragmentManager {
        val settings = parentFragment as? SettingsFragment
            ?: throw IllegalStateException("EpgSourceEditorFragment must be hosted in SettingsFragment overlay")
        return settings.childFragmentManager
    }

    private fun setupSpinners() {
        SpinnerHelper.setItems(
            requireContext(),
            binding.spEpgUpdateInterval,
            EpgUpdateIntervalOptions.labels(requireContext()),
            SpinnerHelper.Theme.DARK
        )
        SpinnerHelper.setItems(
            requireContext(),
            binding.spEpgCacheRetention,
            EpgCacheRetentionOptions.labels(requireContext()),
            SpinnerHelper.Theme.DARK
        )
        SpinnerHelper.setItems(
            requireContext(),
            binding.spEpgTimeShift,
            EpgTimeShiftOptions.labels(requireContext()),
            SpinnerHelper.Theme.DARK
        )
    }

    private fun updateDeleteActionVisibility() {
        val isEditing = sourceId != 0L
        binding.tvDelete.visibility = if (isEditing) View.VISIBLE else View.GONE
        val saveParams = binding.btnSave.layoutParams as android.widget.FrameLayout.LayoutParams
        saveParams.marginStart = if (isEditing) {
            resources.getDimensionPixelSize(R.dimen.form_field_spacing)
        } else {
            0
        }
        binding.btnSave.layoutParams = saveParams
    }

    private fun setSaveInProgress(inProgress: Boolean) {
        isSaving = inProgress
        binding.btnSave.isEnabled = !inProgress
        binding.tvDelete.isEnabled = !inProgress
        binding.etEpgName.isEnabled = !inProgress
        binding.etEpgUrl.isEnabled = !inProgress
        binding.spEpgCacheRetention.isEnabled = !inProgress
        binding.spEpgUpdateInterval.isEnabled = !inProgress
        binding.spEpgTimeShift.isEnabled = !inProgress
        if (inProgress) {
            binding.btnSave.text = ""
            binding.saveProgress.visibility = View.VISIBLE
        } else {
            binding.btnSave.text = getString(R.string.wizard_save)
            binding.saveProgress.visibility = View.GONE
        }
    }

    private fun loadSource() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                existingSource = epgRepository.getSourceById(sourceId)
                existingSource?.let { source ->
                    binding.etEpgName.setText(source.name)
                    binding.etEpgUrl.setText(source.url)
                    binding.spEpgCacheRetention.setSelection(
                        EpgCacheRetentionOptions.indexOf(source.cacheRetentionHours)
                    )
                    binding.spEpgTimeShift.setSelection(
                        EpgTimeShiftOptions.indexOf(source.timeShift)
                    )
                    binding.spEpgUpdateInterval.setSelection(
                        EpgUpdateIntervalOptions.indexOf(source.updateIntervalHours)
                    )
                    updateDeleteActionVisibility()
                } ?: navigateBack()
            } catch (e: Exception) {
                TramaLog.e("EpgSourceEditorFragment", "Error al cargar fuente EPG", e)
                navigateBack()
            }
        }
    }

    private fun saveSource() {
        if (isSaving) return

        val name = binding.etEpgName.text.toString().trim()
        val url = binding.etEpgUrl.text.toString().trim()
        val cacheRetentionHours = EpgCacheRetentionOptions.hoursAt(
            binding.spEpgCacheRetention.selectedItemPosition
        )
        val timeShift = EpgTimeShiftOptions.minutesAt(binding.spEpgTimeShift.selectedItemPosition)
        val updateIntervalHours = EpgUpdateIntervalOptions.hoursAt(
            binding.spEpgUpdateInterval.selectedItemPosition
        )

        binding.tvEpgError.visibility = View.GONE

        if (name.isEmpty()) {
            showError(getString(R.string.editor_epg_name_required))
            return
        }
        if (!PlaylistUrlHelper.isValidServerUrl(url)) {
            showError(getString(R.string.urlIncorrecta))
            return
        }

        setSaveInProgress(true)

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val normalizedUrl = PlaylistUrlHelper.normalizeHttpUrl(url)
                val container = requireAppContainer()
                val playlist = withContext(Dispatchers.IO) {
                    playlistRepository.getPlaylistById(playlistId)
                }
                val shouldValidateContent = sourceId == 0L || existingSource?.url != normalizedUrl
                if (shouldValidateContent) {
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
                                timeShift = timeShift,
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
                            existing.updateIntervalHours != updateIntervalHours
                        ) {
                            container.tvEpgService.invalidateSource(existing.id, playlistId)
                        }
                        epgRepository.update(
                            existing.copy(
                                name = name,
                                url = normalizedUrl,
                                timeShift = timeShift,
                                cacheRetentionHours = cacheRetentionHours,
                                updateIntervalHours = updateIntervalHours
                            )
                        )
                        existing.id
                    }
                } ?: run {
                    setSaveInProgress(false)
                    return@launch
                }

                container.playlistCatalogInvalidator.invalidateAll()
                container.scheduleEpgSourcePreload(savedId, playlist?.userAgent)
                Toast.makeText(requireContext(), R.string.wizard_saved, Toast.LENGTH_SHORT).show()
                navigateBack()
            } catch (e: EpgLoadException) {
                TramaLog.e("EpgSourceEditorFragment", "Error al validar fuente EPG", e)
                setSaveInProgress(false)
                showError(e.message ?: getString(R.string.wizard_generic_error))
            } catch (e: Exception) {
                TramaLog.e("EpgSourceEditorFragment", "Error al guardar fuente EPG", e)
                setSaveInProgress(false)
                showError(getString(R.string.wizard_generic_error))
            }
        }
    }

    private fun confirmDelete() {
        val source = existingSource ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.editor_epg_delete_title)
            .setMessage(R.string.editor_epg_delete_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.wizard_delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val container = requireAppContainer()
                    container.tvEpgService.invalidateSource(source.id, source.playlistId)
                    epgRepository.delete(source)
                    container.playlistCatalogInvalidator.invalidateAll()
                    Toast.makeText(requireContext(), R.string.wizard_deleted, Toast.LENGTH_SHORT).show()
                    navigateBack()
                }
            }
            .show()
    }

    private fun showError(message: String) {
        binding.tvEpgError.text = message
        binding.tvEpgError.visibility = View.VISIBLE
    }

    private fun navigateBack() {
        settingsOverlayManager().popBackStack()
    }
}
