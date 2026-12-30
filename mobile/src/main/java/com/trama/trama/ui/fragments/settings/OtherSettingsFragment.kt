package com.trama.trama.ui.fragments.settings

import android.net.Uri
import android.view.View
import android.widget.AdapterView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.databinding.FragmentSettingsOtherBinding
import com.trama.trama.recording.RecordingMinuteOptions
import com.trama.trama.recording.RecordingSmbConfig
import com.trama.trama.recording.RecordingStorageAccessDialog
import com.trama.trama.recording.RecordingStorageAccessStatus
import com.trama.trama.recording.RecordingStorageManager
import com.trama.trama.recording.RecordingStoragePermissionHelper
import com.trama.trama.recording.RecordingStorageTypeOptions
import com.trama.trama.recording.RecordingDestination
import com.trama.trama.ui.filemanager.FileManagerDialog
import com.trama.trama.ui.filemanager.FileManagerResult
import com.trama.trama.reminders.ReminderMinuteOptions
import com.trama.trama.reminders.SportsEventReminderMinuteOptions
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.fragments.BaseFragment
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

class OtherSettingsFragment :
    BaseFragment<FragmentSettingsOtherBinding>(FragmentSettingsOtherBinding::inflate) {

    private lateinit var viewModel: ConfigViewModel
    private lateinit var recordingStorageManager: RecordingStorageManager
    private var suppressUiCallback = false
    private var displayedConfig: AppConfig? = null

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            Toast.makeText(
                requireContext(),
                R.string.recording_storage_permission_granted,
                Toast.LENGTH_SHORT
            ).show()
            launchFolderPicker()
        } else {
            RecordingStorageAccessDialog.show(
                requireContext(),
                RecordingStorageAccessStatus.PermissionDenied
            )
        }
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onFolderSelected(uri)
        }
    }

    override fun initComponents() {
        val container = requireAppContainer()
        recordingStorageManager = container.recordingStorageManager
        viewModel = ViewModelProvider(
            this,
            container.configViewModelFactory()
        )[ConfigViewModel::class.java]
    }

    /**
     * Interruptor del registro de destinos para el split VPN del router. Se añade por código al
     * final del contenido para no tocar las 4 variantes del layout (portrait/land × móvil/TV). Usa
     * el SMB de Grabaciones de esta misma pantalla.
     */
    private fun addSplitVpnToggle() {
        if (!com.trama.trama.BuildConfig.SPLIT_VPN_AVAILABLE) return
        val content = binding.root.getChildAt(0) as? android.widget.LinearLayout ?: return
        if (content.findViewWithTag<View>(SPLIT_VPN_TAG) != null) return
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val prefs = ctx.getSharedPreferences(
            com.trama.trama.core.net.splitvpn.SplitVpnPrefs.FILE, android.content.Context.MODE_PRIVATE
        )
        // Misma fila que el resto de interruptores (p. ej. "Último canal"): título a la izquierda y
        // Switch de 50x48dp con los mismos tintes a la derecha.
        val box = android.widget.LinearLayout(ctx).apply {
            tag = SPLIT_VPN_TAG
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_rounded_4)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }
        }
        val title = android.widget.TextView(ctx).apply {
            text = getString(R.string.tv_other_split_vpn)
            typeface = androidx.core.content.res.ResourcesCompat.getFont(ctx, R.font.fira_sans_semibold)
            setTextColor(ContextCompat.getColor(ctx, R.color.text_light))
            layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        @Suppress("UseSwitchCompatOrMaterialXml")
        val toggle = android.widget.Switch(ctx).apply {
            minWidth = dp(50)
            minimumHeight = dp(48)
            layoutParams = android.widget.LinearLayout.LayoutParams(dp(50), dp(48))
            thumbTintList = ContextCompat.getColorStateList(ctx, R.color.switch_thumb_dark)
            trackTintList = ContextCompat.getColorStateList(ctx, R.color.switch_thumb_dark)
            isChecked = com.trama.trama.core.net.splitvpn.SplitVpnPrefs.isEnabled(prefs)
            setOnCheckedChangeListener { _, checked ->
                com.trama.trama.core.net.splitvpn.DestinationRecorder.setEnabled(checked)
            }
        }
        box.addView(title)
        box.addView(toggle)
        // Cabecera "Beta" + descripción, igual que las demás subsecciones de "Otros".
        val header = android.widget.TextView(ctx, null, 0, R.style.SettingsSection_Subheader).apply {
            text = getString(R.string.other_settings_beta_header)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = resources.getDimensionPixelSize(R.dimen.settings_subsection_header_margin_top)
                bottomMargin = dp(4)
            }
        }
        val description = android.widget.TextView(ctx, null, 0, R.style.SettingsSection_SubheaderDescription).apply {
            text = getString(R.string.tv_other_split_vpn_sub)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = resources.getDimensionPixelSize(R.dimen.settings_subsection_header_margin_bottom) }
        }
        content.addView(header)
        content.addView(description)
        content.addView(box)
    }

    override fun initUi() {
        addSplitVpnToggle()
        SpinnerHelper.setItems(
            requireContext(),
            binding.spRecordingStartBefore,
            RecordingMinuteOptions.labels(requireContext())
        )
        SpinnerHelper.setItems(
            requireContext(),
            binding.spRecordingStopAfter,
            RecordingMinuteOptions.labels(requireContext())
        )
        SpinnerHelper.setItems(
            requireContext(),
            binding.spRecordingStorageType,
            RecordingStorageTypeOptions.labels(requireContext())
        )
        SpinnerHelper.setItems(
            requireContext(),
            binding.spProgramReminderMinutes,
            ReminderMinuteOptions.labels(requireContext())
        )
        SpinnerHelper.setItems(
            requireContext(),
            binding.spEventReminderMinutes,
            SportsEventReminderMinuteOptions.labels(requireContext())
        )
    }

    override fun initListeners() {
        binding.btnSelectRecordingFolder.setOnClickListener {
            beginFolderSelection()
        }
        binding.btnSelectSmbFolder.setOnClickListener {
            openSmbFolderPicker()
        }

        binding.spRecordingStartBefore.onItemSelectedListener =
            spinnerListener { onRecordingStartBeforeChanged(RecordingMinuteOptions.minutesAt(it)) }
        binding.spRecordingStopAfter.onItemSelectedListener =
            spinnerListener { onRecordingStopAfterChanged(RecordingMinuteOptions.minutesAt(it)) }
        binding.spRecordingStorageType.onItemSelectedListener =
            spinnerListener { onRecordingStorageTypeChanged(RecordingStorageTypeOptions.typeAt(it)) }
        binding.spProgramReminderMinutes.onItemSelectedListener =
            spinnerListener { onProgramMinutesChanged(ReminderMinuteOptions.minutesAt(it)) }
        binding.spEventReminderMinutes.onItemSelectedListener =
            spinnerListener { onEventMinutesChanged(SportsEventReminderMinuteOptions.minutesAt(it)) }

        viewModel.config.observe(viewLifecycleOwner) { config ->
            applyConfig(config)
        }
    }

    private fun applyConfig(config: AppConfig) {
        if (displayedConfig == config) return

        suppressUiCallback = true
        clearSpinnerListeners()

        setSpinnerSelection(
            binding.spRecordingStartBefore,
            RecordingMinuteOptions.indexOfStartBefore(config.recordingStartBeforeMinutes)
        )
        setSpinnerSelection(
            binding.spRecordingStopAfter,
            RecordingMinuteOptions.indexOfStopAfter(config.recordingStopAfterMinutes)
        )
        setSpinnerSelection(
            binding.spRecordingStorageType,
            RecordingStorageTypeOptions.indexOf(config.recordingStorageType)
        )
        setSpinnerSelection(
            binding.spProgramReminderMinutes,
            ReminderMinuteOptions.indexOf(config.programReminderMinutes)
        )
        setSpinnerSelection(
            binding.spEventReminderMinutes,
            SportsEventReminderMinuteOptions.indexOf(config.eventReminderMinutes)
        )

        updateStorageSections(config.recordingStorageType)
        updateFolderStatus(config)
        updateSmbStatus(config)

        binding.root.post {
            restoreSpinnerListeners()
            displayedConfig = config
            suppressUiCallback = false
        }
    }

    private fun updateStorageSections(storageType: RecordingStorageType) {
        val isSmb = storageType == RecordingStorageType.SMB
        binding.itemRecordingInternalStorage.isVisible = !isSmb
        binding.itemRecordingSmbStorage.isVisible = isSmb
    }

    private fun updateFolderStatus(config: AppConfig) {
        if (config.recordingStorageType != RecordingStorageType.INTERNAL) return
        val path = recordingStorageManager.displayPath(config)
        binding.tvRecordingFolderStatus.text = if (path.isNullOrBlank()) {
            getString(R.string.other_settings_recording_folder_default)
        } else {
            getString(R.string.other_settings_recording_folder_selected, path)
        }
        binding.tvRecordingFolderStatus.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (path.isNullOrBlank()) R.color.text_muted else R.color.clr_primary
            )
        )
    }

    /** Un solo texto con el destino (servidor, recurso y carpeta), como en TV. */
    private fun updateSmbStatus(config: AppConfig) {
        if (config.recordingStorageType != RecordingStorageType.SMB) return
        binding.btnSelectSmbFolder.isEnabled = true
        val folderPath = recordingStorageManager.displayPath(config)
        val chosen = config.recordingSmbConnected && !folderPath.isNullOrBlank()
        binding.tvSmbFolderStatus.text = if (chosen) {
            getString(R.string.other_settings_recording_folder_selected, folderPath)
        } else if (config.recordingSmbConnected) {
            getString(R.string.other_settings_recording_smb_folder_root)
        } else {
            getString(R.string.other_settings_recording_smb_folder_default)
        }
        binding.tvSmbFolderStatus.setTextColor(
            ContextCompat.getColor(requireContext(), if (chosen) R.color.clr_primary else R.color.text_muted)
        )
    }

    /** Gestor de archivos único, solo con servidores SMB (el almacenamiento local usa el selector del sistema). */
    private fun openSmbFolderPicker() {
        val container = requireAppContainer()
        FileManagerDialog.show(
            context = requireContext(),
            lifecycleOwner = viewLifecycleOwner,
            request = FileManagerDialog.Request(
                title = getString(R.string.other_settings_recording_smb_select_folder),
                mode = FileManagerDialog.Mode.PICK_FOLDER,
                includeLocal = false
            ),
            smbClient = container.recordingSmbClient,
            servers = container.smbServerRepository
        ) { result ->
            if (result is FileManagerResult.Smb) {
                viewModel.applyRecordingDestination { RecordingDestination.smb(it, result.server, result.relativePath) }
                Toast.makeText(requireContext(), R.string.recording_storage_folder_saved, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshFolderStatus() {
        displayedConfig?.let(::updateFolderStatus)
    }

    private fun beginFolderSelection() {
        if (RecordingStoragePermissionHelper.requiresRuntimePermission() &&
            !RecordingStoragePermissionHelper.hasPermission(requireContext())
        ) {
            storagePermissionLauncher.launch(RecordingStoragePermissionHelper.permissions())
            return
        }
        launchFolderPicker()
    }

    private fun launchFolderPicker() {
        folderPickerLauncher.launch(null)
    }

    private fun onFolderSelected(uri: Uri) {
        recordingStorageManager.persistTreeUri(uri)
        viewModel.setRecordingStorageTreeUri(uri.toString())
        viewModel.setRecordingInternalFolder(null)
        Toast.makeText(
            requireContext(),
            R.string.recording_storage_folder_saved,
            Toast.LENGTH_SHORT
        ).show()
        refreshFolderStatus()
    }

    private fun onRecordingStartBeforeChanged(minutes: Int) {
        if (displayedConfig?.recordingStartBeforeMinutes == minutes) return
        viewModel.setRecordingStartBeforeMinutes(minutes)
    }

    private fun onRecordingStopAfterChanged(minutes: Int) {
        if (displayedConfig?.recordingStopAfterMinutes == minutes) return
        viewModel.setRecordingStopAfterMinutes(minutes)
    }

    private fun onRecordingStorageTypeChanged(type: RecordingStorageType) {
        if (displayedConfig?.recordingStorageType == type) return
        viewModel.setRecordingStorageType(type)
        updateStorageSections(type)
        if (type == RecordingStorageType.INTERNAL) {
            requestStoragePermissionIfNeeded()
        }
    }

    private fun requestStoragePermissionIfNeeded() {
        if (!RecordingStoragePermissionHelper.requiresRuntimePermission()) return
        if (RecordingStoragePermissionHelper.hasPermission(requireContext())) return
        storagePermissionLauncher.launch(RecordingStoragePermissionHelper.permissions())
    }

    private fun onProgramMinutesChanged(minutes: Int) {
        if (displayedConfig?.programReminderMinutes == minutes) return
        viewModel.setProgramReminderMinutes(minutes)
        resyncReminders()
    }

    private fun onEventMinutesChanged(minutes: Int) {
        if (displayedConfig?.eventReminderMinutes == minutes) return
        viewModel.setEventReminderMinutes(minutes)
        resyncReminders(resyncSportsFeatured = true)
    }

    private fun resyncReminders(resyncSportsFeatured: Boolean = false) {
        viewLifecycleOwner.lifecycleScope.launch {
            val container = requireAppContainer()
            container.reminderScheduler.syncWithDatabase()
            if (resyncSportsFeatured) {
                container.scheduleFeaturedSportsReminderSync()
            }
        }
    }

    private fun clearSpinnerListeners() {
        binding.spRecordingStartBefore.onItemSelectedListener = null
        binding.spRecordingStopAfter.onItemSelectedListener = null
        binding.spRecordingStorageType.onItemSelectedListener = null
        binding.spProgramReminderMinutes.onItemSelectedListener = null
        binding.spEventReminderMinutes.onItemSelectedListener = null
    }

    private fun restoreSpinnerListeners() {
        binding.spRecordingStartBefore.onItemSelectedListener =
            spinnerListener { onRecordingStartBeforeChanged(RecordingMinuteOptions.minutesAt(it)) }
        binding.spRecordingStopAfter.onItemSelectedListener =
            spinnerListener { onRecordingStopAfterChanged(RecordingMinuteOptions.minutesAt(it)) }
        binding.spRecordingStorageType.onItemSelectedListener =
            spinnerListener { onRecordingStorageTypeChanged(RecordingStorageTypeOptions.typeAt(it)) }
        binding.spProgramReminderMinutes.onItemSelectedListener =
            spinnerListener { onProgramMinutesChanged(ReminderMinuteOptions.minutesAt(it)) }
        binding.spEventReminderMinutes.onItemSelectedListener =
            spinnerListener { onEventMinutesChanged(SportsEventReminderMinuteOptions.minutesAt(it)) }
    }

    private fun setSpinnerSelection(spinner: android.widget.Spinner, index: Int) {
        if (spinner.selectedItemPosition != index) {
            spinner.setSelection(index, false)
        }
    }

    private fun setEditTextIfChanged(editText: android.widget.EditText, value: String) {
        if (editText.text.toString() != value) {
            editText.setText(value)
        }
    }

    private fun spinnerListener(onSelected: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            if (suppressUiCallback) return
            onSelected(position)
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }


    private companion object {
        const val SPLIT_VPN_TAG = "split_vpn_toggle"
    }
}
