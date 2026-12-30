package com.trama.trama.ui.fragments.settings

import android.content.Intent
import android.net.Uri
import android.os.Process
import com.trama.trama.core.util.CatalogDebugLog
import android.widget.CompoundButton
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.backup.pipeline.BackupReadResult
import com.trama.trama.backup.pipeline.BackupRejectionCode
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.databinding.FragmentSettingsGeneralBinding
import com.trama.trama.recording.RecordingSmbConfig
import com.trama.trama.data.repository.toRecordingConfig
import com.trama.trama.ui.filemanager.FileManagerDialog
import com.trama.trama.ui.filemanager.FileManagerResult
import com.trama.trama.ui.common.AppLocaleRestartDialog
import com.trama.trama.ui.common.TramaDialog
import com.trama.trama.ui.common.RegionPreferencesBinder
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.BaseFragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GeneralSettingsFragment :
    BaseFragment<FragmentSettingsGeneralBinding>(
        FragmentSettingsGeneralBinding::inflate
    ) {

    private lateinit var viewModel: ConfigViewModel
    private var suppressUiCallback = false
    private var displayedConfig: AppConfig? = null
    private lateinit var regionBinder: RegionPreferencesBinder
    private var busyDialog: AlertDialog? = null

    private val createBackupDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)
    ) { uri -> if (uri != null) writeBackupToSafUri(uri) }

    private val openBackupDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) importBackupFromUri(uri) }

    override fun initComponents() {
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.configViewModelFactory()
        )[ConfigViewModel::class.java]

        regionBinder = RegionPreferencesBinder(
            languageSpinner = binding.spLanguage,
            countrySpinner = binding.spCountry,
            scope = viewLifecycleOwner.lifecycleScope,
            loadConfig = { container.configRepository.currentConfig() },
            onRegionChanged = { languageCode, countryCode ->
                container.configRepository.setRegion(languageCode, countryCode)
            },
            onLanguageChanged = { languageCode ->
                AppLocaleRestartDialog.show(requireActivity(), languageCode)
            },
            onLanguageChangeReverted = {
                AppLocaleRestartDialog.dismiss()
            }
        )
    }

    override fun initUi() {
        regionBinder.setup(requireContext())
    }

    override fun initListeners() {
        viewModel.config.observe(viewLifecycleOwner) { config ->
            applyConfig(config)
        }

        binding.switchLastChannel.setOnCheckedChangeListener(booleanListener { checked ->
            if (displayedConfig?.lastChannelOnStart == checked) return@booleanListener
            viewModel.setLastChannelOnStart(checked)
        })
        binding.switchDoubleConfirmation.setOnCheckedChangeListener(booleanListener { checked ->
            if (displayedConfig?.confirmExitOnBack == checked) return@booleanListener
            viewModel.setConfirmExitOnBack(checked)
        })

        binding.itemBackup.setOnClickListener { startExportFlow() }
        binding.itemReset.setOnClickListener { startImportFlow() }
    }

    private fun applyConfig(config: AppConfig) {
        if (displayedConfig != null &&
            displayedConfig!!.languageCode.equals(config.languageCode, ignoreCase = true) &&
            displayedConfig!!.countryCode.equals(config.countryCode, ignoreCase = true) &&
            displayedConfig!!.lastChannelOnStart == config.lastChannelOnStart &&
            displayedConfig!!.confirmExitOnBack == config.confirmExitOnBack
        ) {
            return
        }

        suppressUiCallback = true
        regionBinder.syncFromConfig(config)

        if (binding.switchLastChannel.isChecked != config.lastChannelOnStart) {
            binding.switchLastChannel.isChecked = config.lastChannelOnStart
        }
        if (binding.switchDoubleConfirmation.isChecked != config.confirmExitOnBack) {
            binding.switchDoubleConfirmation.isChecked = config.confirmExitOnBack
        }

        displayedConfig = config
        binding.spLanguage.post { suppressUiCallback = false }
    }

    private fun booleanListener(
        onChanged: (Boolean) -> Unit
    ): CompoundButton.OnCheckedChangeListener {
        return CompoundButton.OnCheckedChangeListener { _, isChecked ->
            if (suppressUiCallback) return@OnCheckedChangeListener
            onChanged(isChecked)
        }
    }

    // ---------------------------------------------------------------------
    // Exportar
    // ---------------------------------------------------------------------

    private fun startExportFlow() {
        // En móvil el destino local usa el selector del sistema; el gestor de archivos solo sirve SAMBA.
        TramaDialog.showChoice(
            context = requireContext(),
            title = getString(R.string.backup_export_destination_title),
            options = listOf(
                getString(R.string.backup_export_destination_local),
                getString(R.string.backup_export_destination_smb)
            )
        ) { which ->
            if (which == 0) launchSafExport() else openSmbExportFolderPicker()
        }
    }

    private fun launchSafExport() {
        createBackupDocumentLauncher.launch(defaultBackupFileName())
    }

    private fun writeBackupToSafUri(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_export_busy)
            val container = requireAppContainer()
            val outcome = runCatching {
                val bytes = withContext(Dispatchers.IO) { container.backupManager.createBackup() }
                withContext(Dispatchers.IO) {
                    val stream = requireContext().contentResolver.openOutputStream(uri)
                        ?: error("No se pudo abrir el destino seleccionado")
                    stream.use { it.write(bytes) }
                }
            }
            hideBusy()
            outcome.onSuccess {
                Toast.makeText(requireContext(), R.string.backup_export_success, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(requireContext(), R.string.backup_export_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openSmbExportFolderPicker() {
        val container = requireAppContainer()
        FileManagerDialog.show(
            context = requireContext(),
            lifecycleOwner = viewLifecycleOwner,
            request = FileManagerDialog.Request(
                title = getString(R.string.file_browser_export_folder_title),
                mode = FileManagerDialog.Mode.PICK_FOLDER,
                includeLocal = false
            ),
            smbClient = container.recordingSmbClient,
            servers = container.smbServerRepository
        ) { result ->
            if (result is FileManagerResult.Smb) {
                writeBackupToSmb(result.server.toRecordingConfig(), result.relativePath)
            }
        }
    }

    private fun writeBackupToSmb(smbConfig: RecordingSmbConfig, folderPath: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_export_busy)
            val container = requireAppContainer()
            val outcome = runCatching {
                val bytes = withContext(Dispatchers.IO) { container.backupManager.createBackup() }
                withContext(Dispatchers.IO) {
                    val opened = container.recordingSmbClient
                        .openOutputFile(smbConfig, folderPath, defaultBackupFileName())
                        .getOrThrow()
                    try {
                        opened.outputStream.write(bytes)
                        opened.outputStream.flush()
                    } finally {
                        opened.close()
                    }
                }
            }
            hideBusy()
            outcome.onSuccess {
                Toast.makeText(requireContext(), R.string.backup_export_success, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(requireContext(), R.string.backup_export_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun defaultBackupFileName(): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "trama_backup_$timestamp.trama"
    }

    // ---------------------------------------------------------------------
    // Importar / restaurar
    // ---------------------------------------------------------------------

    private fun startImportFlow() {
        TramaDialog.showChoice(
            context = requireContext(),
            title = getString(R.string.backup_import_choose_source_title),
            options = listOf(
                getString(R.string.backup_import_source_file),
                getString(R.string.backup_import_source_smb)
            )
        ) { which ->
            if (which == 0) openBackupDocumentLauncher.launch(arrayOf("*/*")) else openSmbFilePicker()
        }
    }

    private fun openSmbFilePicker() {
        val container = requireAppContainer()
        FileManagerDialog.show(
            context = requireContext(),
            lifecycleOwner = viewLifecycleOwner,
            request = FileManagerDialog.Request(
                title = getString(R.string.dialog_smb_file_picker_title),
                mode = FileManagerDialog.Mode.PICK_FILE,
                includeLocal = false,
                fileFilter = { name -> name.endsWith(".trama", ignoreCase = true) }
            ),
            smbClient = container.recordingSmbClient,
            servers = container.smbServerRepository
        ) { result ->
            if (result is FileManagerResult.Smb) {
                importBackupFromSmb(result.server.toRecordingConfig(), result.relativePath)
            }
        }
    }

    private fun importBackupFromSmb(smbConfig: RecordingSmbConfig, relativePath: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy)
            val container = requireAppContainer()
            val bytes = withContext(Dispatchers.IO) {
                container.backupSmbFileReader.read(smbConfig, relativePath)
            }.getOrNull()

            if (bytes == null) {
                hideBusy()
                showImportError(getString(R.string.backup_import_error_read))
                return@launch
            }

            processImportedBytes(bytes)
        }
    }

    private fun importBackupFromUri(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy)

            val bytes = runCatching {
                withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("No se pudo abrir el archivo seleccionado")
                }
            }.getOrNull()

            if (bytes == null) {
                hideBusy()
                showImportError(getString(R.string.backup_import_error_read))
                return@launch
            }

            processImportedBytes(bytes)
        }
    }

    /** Llamado ya dentro de un [viewLifecycleOwner.lifecycleScope.launch] con el diálogo de espera visible. */
    private suspend fun processImportedBytes(bytes: ByteArray) {
        val container = requireAppContainer()
        val result = withContext(Dispatchers.Default) { container.backupManager.readBackup(bytes) }
        hideBusy()

        when (result) {
            is BackupReadResult.Rejected -> showImportError(messageForRejection(result.code))
            is BackupReadResult.Success -> confirmAndRestore(result)
        }
    }

    private fun confirmAndRestore(result: BackupReadResult.Success) {
        if (!isAdded) return
        TramaDialog.show(
            context = requireContext(),
            title = getString(R.string.backup_import_confirm_title),
            message = getString(R.string.backup_import_confirm_message),
            positiveText = getString(R.string.backup_import_confirm_positive),
            negativeText = getString(android.R.string.cancel),
            cancelable = false
        ) { performRestore(result) }
    }

    private fun performRestore(result: BackupReadResult.Success) {
        viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy_restoring)
            val container = requireAppContainer()
            val restoreStartedAt = CatalogDebugLog.now()
            CatalogDebugLog.restore("START (mobile) modules=${result.moduleData.keys}")
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val dbStartedAt = CatalogDebugLog.now()
                    val staleCatalogPlaylistIds = container.backupManager.restoreBackup(result.moduleData)
                    CatalogDebugLog.restore(
                        "DB replaced durationMs=${CatalogDebugLog.elapsedMs(dbStartedAt)} " +
                            "stalePlaylistIds=$staleCatalogPlaylistIds"
                    )
                    if (staleCatalogPlaylistIds.isNotEmpty()) {
                        // La caché de catálogo (canales/películas/series) y las categorías
                        // guardadas quedan potencialmente obsoletas/mezcladas tras restaurar
                        // `playlists` (ids autogenerados reutilizados) — se purgan aquí, antes del
                        // reinicio, para que la comprobación de "playlist sin sincronizar" en el
                        // arranque (MainActivity.runScheduledPlaylistUpdates) dispare una
                        // resincronización real en vez de dar por buena una caché obsoleta.
                        container.catalogIngestionService.clearPlaylistsCatalog(staleCatalogPlaylistIds)
                        container.playlistRepository.clearCategoriesFor(staleCatalogPlaylistIds)
                        staleCatalogPlaylistIds.forEach { container.catalogDetailRepository.clearPersistedCache(it) }
                        // Mismo motivo: el carrusel y el top TMDB del Inicio tienen su propia
                        // caché en disco (independiente de Room) que puede seguir señalando
                        // contenido de la playlist anterior con ese mismo id — se borra del todo
                        // (sin dejar el "último conocido" como marcador de posición, a diferencia
                        // del caso normal de añadir/quitar una lista) para que Inicio arranque en
                        // estado de carga real en vez de mostrar algo obsoleto o roto.
                        container.homeCarouselRepository.clearCache()
                        container.homeTmdbRepository.invalidateCache()
                        CatalogDebugLog.restore("categories+detail+home caches cleared")
                    }
                }
            }
            CatalogDebugLog.restore(
                "END success=${outcome.isSuccess} totalMs=${CatalogDebugLog.elapsedMs(restoreStartedAt)}"
            )
            outcome.onSuccess {
                CatalogDebugLog.restore("RESTART app (killProcess)")
                restartApp()
            }.onFailure {
                hideBusy()
                Toast.makeText(requireContext(), R.string.backup_import_restore_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun restartApp() {
        val activity = activity ?: return
        val launchIntent = activity.packageManager.getLaunchIntentForPackage(activity.packageName) ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(launchIntent)
        activity.finishAffinity()
        Process.killProcess(Process.myPid())
    }

    private fun messageForRejection(code: BackupRejectionCode): String = when (code) {
        BackupRejectionCode.INTEGRITY_CHECK_FAILED -> getString(R.string.backup_import_error_integrity)
        BackupRejectionCode.TOO_SMALL,
        BackupRejectionCode.INVALID_HEADER -> getString(R.string.backup_import_error_not_trama)
        BackupRejectionCode.UNSUPPORTED_KEY_VERSION -> getString(R.string.backup_import_error_unsupported)
        BackupRejectionCode.CORRUPT_CONTENT,
        BackupRejectionCode.MALFORMED_CONTENT -> getString(R.string.backup_import_error_corrupt)
        BackupRejectionCode.INVALID_MANIFEST,
        BackupRejectionCode.MODULE_VALIDATION_FAILED -> getString(R.string.backup_import_error_invalid_data)
    }

    private fun showImportError(message: String) {
        if (!isAdded) return
        TramaDialog.show(
            context = requireContext(),
            title = getString(R.string.backup_import_invalid_title),
            message = message,
            positiveText = getString(android.R.string.ok)
        )
    }

    // ---------------------------------------------------------------------
    // Estado ocupado
    // ---------------------------------------------------------------------

    private fun showBusy(messageRes: Int) {
        hideBusy()
        if (!isAdded) return
        busyDialog = TramaDialog.showBusy(requireContext(), getString(messageRes))
    }

    private fun hideBusy() {
        busyDialog?.dismiss()
        busyDialog = null
    }

    override fun onDestroyView() {
        hideBusy()
        super.onDestroyView()
    }

    companion object {
        private const val BACKUP_MIME_TYPE = "application/octet-stream"
    }
}
