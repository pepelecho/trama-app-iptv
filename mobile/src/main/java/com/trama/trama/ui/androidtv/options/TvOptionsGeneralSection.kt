package com.trama.trama.ui.androidtv.options

import android.content.Context
import android.content.Intent
import android.os.Process
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.backup.pipeline.BackupReadResult
import com.trama.trama.backup.pipeline.BackupRejectionCode
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.recording.LocalStorageAccess
import com.trama.trama.data.repository.toRecordingConfig
import com.trama.trama.ui.filemanager.FileManagerDialog
import com.trama.trama.ui.filemanager.FileManagerResult
import com.trama.trama.recording.RecordingSmbConfig
import com.trama.trama.tv.TvBackgroundLaunch
import com.trama.trama.tv.TvWakeWatchService
import com.trama.trama.data.worker.TvWakeWatchScheduler
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.common.AppData
import com.trama.trama.ui.common.AppLocaleRestartDialog
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.settings.ConfigViewModel
import com.trama.trama.ui.sports.SportsCountryNotifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Contenido TV de la sección General.
 * Misma funcionalidad que [com.trama.trama.ui.fragments.settings.GeneralSettingsFragment],
 * presentación 100 % TV (filas + selectores D-pad). No modifica UI móvil.
 */
class TvOptionsGeneralSection(
    private val host: Fragment
) {

    private val viewModel: ConfigViewModel by lazy {
        val container = host.requireAppContainer()
        ViewModelProvider(host, container.configViewModelFactory())[ConfigViewModel::class.java]
    }

    private var displayedConfig: AppConfig? = null
    private var busyDialog: AlertDialog? = null
    private var languageRow: View? = null
    private var countryRow: View? = null
    private var lastChannelToggle: TvOptionsToggleHandle? = null
    private var confirmExitToggle: TvOptionsToggleHandle? = null
    private var openOnBootToggle: TvOptionsToggleHandle? = null
    private var openAfterWakeToggle: TvOptionsToggleHandle? = null
    private var observing = false
    private var forceUiSync = false

    fun bind(rows: LinearLayout) {
        rows.removeAllViews()
        forceUiSync = true
        val ctx = host.requireContext()

        languageRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.opcionLanguage),
            trailing = "—",
            showChevron = true,
            onActivate = { openLanguagePicker() }
        )
        rows.addView(languageRow)

        countryRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.opcionCountry),
            trailing = "—",
            showChevron = true,
            onActivate = { openCountryPicker() }
        )
        rows.addView(countryRow)

        // ---- Solo TV: arranque automático (TvDevicePrefs, fuera de AppConfig/backup) ----
        // Las dos dependen del permiso "Mostrar sobre otras apps" (TvBackgroundLaunch): al
        // activarlas se propone concederlo; el ajuste queda guardado igualmente. El subtítulo
        // refleja el permiso REAL (ver openOnBootSubtitle/refreshPermissionSubtitles) -- confirmado
        // en un Google TV Streamer real que esa pantalla de ajustes abre la lista de TODAS las
        // apps (no un acceso directo a Trama), así que es fácil volver sin haberlo concedido de
        // verdad y, sin este aviso, la fila seguía diciendo la descripción normal como si nada.
        val tvPrefs = host.requireAppContainer().tvDevicePrefs
        openOnBootToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.tv_general_open_on_boot),
            subtitle = openOnBootSubtitle(ctx, tvPrefs.openOnBoot),
            initiallyOn = tvPrefs.openOnBoot,
            onToggle = { checked ->
                tvPrefs.openOnBoot = checked
                if (checked) TvBackgroundLaunch.promptPermissionIfNeeded(host.requireActivity())
                refreshPermissionSubtitles()
            }
        )
        openOnBootToggle!!.view.tag = "general:open_on_boot"
        rows.addView(openOnBootToggle!!.view)

        openAfterWakeToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.tv_general_open_after_wake),
            subtitle = openAfterWakeSubtitle(ctx, tvPrefs.openAfterWake),
            initiallyOn = tvPrefs.openAfterWake,
            onToggle = { checked ->
                tvPrefs.openAfterWake = checked
                if (checked) {
                    TvWakeWatchService.start(ctx)
                    TvWakeWatchScheduler.ensureScheduled(ctx)
                    TvBackgroundLaunch.promptPermissionIfNeeded(host.requireActivity())
                } else {
                    TvWakeWatchService.stop(ctx)
                    TvWakeWatchScheduler.cancel(ctx)
                }
                refreshPermissionSubtitles()
            }
        )
        openAfterWakeToggle!!.view.tag = "general:open_after_wake"
        rows.addView(openAfterWakeToggle!!.view)

        lastChannelToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.opcionGeneral3),
            initiallyOn = displayedConfig?.lastChannelOnStart == true,
            onToggle = { checked ->
                if (displayedConfig?.lastChannelOnStart == checked) return@toggleRow
                viewModel.setLastChannelOnStart(checked)
            }
        )
        rows.addView(lastChannelToggle!!.view)

        confirmExitToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.opcionGeneral4),
            initiallyOn = displayedConfig?.confirmExitOnBack == true,
            onToggle = { checked ->
                if (displayedConfig?.confirmExitOnBack == checked) return@toggleRow
                viewModel.setConfirmExitOnBack(checked)
            }
        )
        rows.addView(confirmExitToggle!!.view)

        rows.addView(
            TvOptionsRows.actionRow(
                parent = rows,
                title = ctx.getString(R.string.opcionGeneral7),
                showChevron = true,
                onActivate = { startExportFlow() }
            )
        )
        rows.addView(
            TvOptionsRows.actionRow(
                parent = rows,
                title = ctx.getString(R.string.opcionGeneral8),
                showChevron = true,
                onActivate = { startImportFlow() }
            )
        )

        ensureObserving()
        displayedConfig?.let { applyConfig(it) }
            ?: host.viewLifecycleOwner.lifecycleScope.launch {
                val config = withContext(Dispatchers.IO) {
                    host.requireAppContainer().configRepository.currentConfig()
                }
                applyConfig(config)
            }
    }

    fun onDestroyView() {
        hideBusy()
    }

    /**
     * Refresca el aviso de permiso de las dos filas de arranque automático. Conceder (o no) el
     * permiso en los ajustes del sistema no dispara ningún callback hacia la app -- sin esto, el
     * usuario podía volver de esa pantalla (en Google TV, una lista con TODAS las apps, no un
     * acceso directo a Trama, fácil de dejar sin tocar por error) y la fila seguía mostrando la
     * descripción normal como si el arranque automático fuera a funcionar. TvOptionsFragment la
     * llama en onResume mientras esta sección esté visible.
     */
    fun refreshPermissionSubtitles() {
        val ctx = host.context ?: return
        val tvPrefs = host.requireAppContainer().tvDevicePrefs
        openOnBootToggle?.view?.let {
            TvOptionsRows.updateSubtitle(it, openOnBootSubtitle(ctx, tvPrefs.openOnBoot))
        }
        openAfterWakeToggle?.view?.let {
            TvOptionsRows.updateSubtitle(it, openAfterWakeSubtitle(ctx, tvPrefs.openAfterWake))
        }
    }

    private fun openOnBootSubtitle(ctx: Context, enabled: Boolean): String =
        if (enabled && !TvBackgroundLaunch.canLaunchFromBackground(ctx)) {
            ctx.getString(R.string.tv_general_permission_missing_sub)
        } else {
            ctx.getString(R.string.tv_general_open_on_boot_sub)
        }

    private fun openAfterWakeSubtitle(ctx: Context, enabled: Boolean): String =
        if (enabled && !TvBackgroundLaunch.canLaunchFromBackground(ctx)) {
            ctx.getString(R.string.tv_general_permission_missing_sub)
        } else {
            ctx.getString(R.string.tv_note_may_not_work_all_devices)
        }

    private fun ensureObserving() {
        if (observing) return
        observing = true
        viewModel.config.observe(host.viewLifecycleOwner) { config ->
            applyConfig(config)
        }
    }

    private fun applyConfig(config: AppConfig) {
        if (!forceUiSync &&
            displayedConfig != null &&
            displayedConfig!!.languageCode.equals(config.languageCode, ignoreCase = true) &&
            displayedConfig!!.countryCode.equals(config.countryCode, ignoreCase = true) &&
            displayedConfig!!.lastChannelOnStart == config.lastChannelOnStart &&
            displayedConfig!!.confirmExitOnBack == config.confirmExitOnBack
        ) {
            return
        }
        forceUiSync = false
        displayedConfig = config
        SportsCountryNotifier.syncFromConfig(config.countryCode)

        val langIdx = AppData.languageIndexFor(config.languageCode)
        val countryIdx = AppData.countryIndexFor(config.countryCode)
        languageRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                AppData.languageLabels(host.requireContext()).getOrElse(langIdx) { "—" }
            )
        }
        countryRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                AppData.COUNTRIES.getOrElse(countryIdx) { "—" }
            )
        }
        lastChannelToggle?.setChecked(config.lastChannelOnStart)
        confirmExitToggle?.setChecked(config.confirmExitOnBack)
    }

    private fun openLanguagePicker() {
        val labels = AppData.languageLabels(host.requireContext())
        val current = AppData.languageIndexFor(displayedConfig?.languageCode ?: AppConfig.DEFAULT_LANGUAGE)
        TvSettingsChoiceDialog.show(
            context = host.requireContext(),
            title = host.getString(R.string.opcionLanguage),
            options = labels,
            onSelected = { index ->
                if (index == current) return@show
                val languageCode = AppData.languageCodeAt(index)
                val countryCode = displayedConfig?.countryCode ?: AppConfig.DEFAULT_COUNTRY
                persistRegion(languageCode, countryCode, languageChanged = true)
            }
        )
    }

    private fun openCountryPicker() {
        val labels = AppData.COUNTRIES
        val current = AppData.countryIndexFor(displayedConfig?.countryCode ?: AppConfig.DEFAULT_COUNTRY)
        TvSettingsChoiceDialog.show(
            context = host.requireContext(),
            title = host.getString(R.string.opcionCountry),
            options = labels,
            onSelected = { index ->
                if (index == current) return@show
                val countryCode = AppData.countryCodeAt(index)
                val languageCode = displayedConfig?.languageCode ?: AppConfig.DEFAULT_LANGUAGE
                SportsCountryNotifier.notifyCountryChanged(countryCode)
                persistRegion(languageCode, countryCode, languageChanged = false)
            }
        )
    }

    private fun persistRegion(
        languageCode: String,
        countryCode: String,
        languageChanged: Boolean
    ) {
        host.viewLifecycleOwner.lifecycleScope.launch {
            val activeLanguage = AppLocale.sessionLanguageCode()
            withContext(Dispatchers.IO) {
                host.requireAppContainer().configRepository.setRegion(languageCode, countryCode)
            }
            if (languageChanged && !activeLanguage.equals(languageCode, ignoreCase = true)) {
                AppLocaleRestartDialog.show(host.requireActivity(), languageCode)
            } else {
                AppLocaleRestartDialog.dismiss()
            }
        }
    }

    // -------------------------------------------------------------------------
    // Backup / restore (misma lógica que GeneralSettingsFragment). Variación TV: el destino/origen
    // "local" no usa el selector de documentos del sistema (en TV no existe, ver LocalStorageAccess)
    // sino el mismo navegador de carpetas/archivos que SMB sobre el almacenamiento del dispositivo,
    // previa petición del permiso "Acceso a todos los archivos".
    // -------------------------------------------------------------------------

    private fun startExportFlow() {
        val activity = host.activity ?: return
        val container = host.requireAppContainer()
        FileManagerDialog.show(
            context = host.requireContext(),
            lifecycleOwner = host.viewLifecycleOwner,
            request = FileManagerDialog.Request(
                title = host.getString(R.string.file_browser_export_folder_title),
                mode = FileManagerDialog.Mode.PICK_FOLDER,
                includeLocal = true,
                beforeLocal = { LocalStorageAccess.promptIfNeeded(activity) }
            ),
            smbClient = container.recordingSmbClient,
            servers = container.smbServerRepository
        ) { result ->
            when (result) {
                is FileManagerResult.Local -> writeBackupToLocalFolder(result.path)
                is FileManagerResult.Smb -> writeBackupToSmb(result.server.toRecordingConfig(), result.relativePath)
            }
        }
    }

    private fun writeBackupToLocalFolder(folderPath: String) {
        host.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_export_busy)
            val container = host.requireAppContainer()
            val outcome = runCatching {
                val bytes = withContext(Dispatchers.IO) { container.backupManager.createBackup() }
                withContext(Dispatchers.IO) {
                    val folder = java.io.File(folderPath)
                    if (!folder.isDirectory && !folder.mkdirs()) error("No se pudo abrir el destino seleccionado")
                    java.io.File(folder, defaultBackupFileName()).outputStream().use { it.write(bytes) }
                }
            }
            hideBusy()
            outcome.onSuccess {
                Toast.makeText(host.requireContext(), R.string.backup_export_success, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(host.requireContext(), R.string.backup_export_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun writeBackupToSmb(smbConfig: RecordingSmbConfig, folderPath: String) {
        host.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_export_busy)
            val container = host.requireAppContainer()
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
                Toast.makeText(host.requireContext(), R.string.backup_export_success, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(host.requireContext(), R.string.backup_export_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun defaultBackupFileName(): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "trama_backup_$timestamp.trama"
    }

    private fun startImportFlow() {
        val activity = host.activity ?: return
        val container = host.requireAppContainer()
        FileManagerDialog.show(
            context = host.requireContext(),
            lifecycleOwner = host.viewLifecycleOwner,
            request = FileManagerDialog.Request(
                title = host.getString(R.string.dialog_smb_file_picker_title),
                mode = FileManagerDialog.Mode.PICK_FILE,
                includeLocal = true,
                fileFilter = { name -> name.endsWith(".trama", ignoreCase = true) },
                beforeLocal = { LocalStorageAccess.promptIfNeeded(activity) }
            ),
            smbClient = container.recordingSmbClient,
            servers = container.smbServerRepository
        ) { result ->
            when (result) {
                is FileManagerResult.Local -> importFromLocalFile(result.path)
                is FileManagerResult.Smb -> importBackupFromSmb(result.server.toRecordingConfig(), result.relativePath)
            }
        }
    }

    private fun importBackupFromSmb(smbConfig: RecordingSmbConfig, relativePath: String) {
        host.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy)
            val container = host.requireAppContainer()
            val bytes = withContext(Dispatchers.IO) {
                container.backupSmbFileReader.read(smbConfig, relativePath)
            }.getOrNull()
            if (bytes == null) {
                hideBusy()
                showImportError(host.getString(R.string.backup_import_error_read))
                return@launch
            }
            processImportedBytes(bytes)
        }
    }

    private fun importFromLocalFile(path: String) {
        host.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy)
            val bytes = runCatching {
                withContext(Dispatchers.IO) { java.io.File(path).readBytes() }
            }.getOrNull()
            if (bytes == null) {
                hideBusy()
                showImportError(host.getString(R.string.backup_import_error_read))
                return@launch
            }
            processImportedBytes(bytes)
        }
    }

    private suspend fun processImportedBytes(bytes: ByteArray) {
        val container = host.requireAppContainer()
        val result = withContext(Dispatchers.Default) { container.backupManager.readBackup(bytes) }
        hideBusy()
        when (result) {
            is BackupReadResult.Rejected -> showImportError(messageForRejection(result.code))
            is BackupReadResult.Success -> confirmAndRestore(result)
        }
    }

    private fun confirmAndRestore(result: BackupReadResult.Success) {
        if (!host.isAdded) return
        TvSettingsChoiceDialog.show(
            context = host.requireContext(),
            title = host.getString(R.string.backup_import_confirm_title),
            options = listOf(
                host.getString(android.R.string.cancel),
                host.getString(R.string.backup_import_confirm_positive)
            ),
            onSelected = { which ->
                if (which == 1) performRestore(result)
            }
        )
    }

    private fun performRestore(result: BackupReadResult.Success) {
        host.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy_restoring)
            val container = host.requireAppContainer()
            val restoreStartedAt = CatalogDebugLog.now()
            CatalogDebugLog.restore("START (TV) modules=${result.moduleData.keys}")
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val dbStartedAt = CatalogDebugLog.now()
                    val staleCatalogPlaylistIds =
                        container.backupManager.restoreBackup(result.moduleData)
                    CatalogDebugLog.restore(
                        "DB replaced durationMs=${CatalogDebugLog.elapsedMs(dbStartedAt)} " +
                            "stalePlaylistIds=$staleCatalogPlaylistIds"
                    )
                    if (staleCatalogPlaylistIds.isNotEmpty()) {
                        container.catalogIngestionService.clearPlaylistsCatalog(staleCatalogPlaylistIds)
                        val categoriesStartedAt = CatalogDebugLog.now()
                        container.playlistRepository.clearCategoriesFor(staleCatalogPlaylistIds)
                        staleCatalogPlaylistIds.forEach {
                            container.catalogDetailRepository.clearPersistedCache(it)
                        }
                        container.homeCarouselRepository.clearCache()
                        container.homeTmdbRepository.invalidateCache()
                        CatalogDebugLog.restore(
                            "categories+detail+home caches cleared durationMs=" +
                                CatalogDebugLog.elapsedMs(categoriesStartedAt)
                        )
                    }
                }
            }
            CatalogDebugLog.restore(
                "END success=${outcome.isSuccess} totalMs=${CatalogDebugLog.elapsedMs(restoreStartedAt)}"
            )
            outcome.onSuccess { restartApp() }
                .onFailure {
                    hideBusy()
                    Toast.makeText(
                        host.requireContext(),
                        R.string.backup_import_restore_error,
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    private fun restartApp() {
        val activity = host.activity ?: return
        CatalogDebugLog.restore("RESTART app (killProcess)")
        val launchIntent = AppLocale.createPlatformLaunchIntent(activity) ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(launchIntent)
        activity.finishAffinity()
        Process.killProcess(Process.myPid())
    }

    private fun messageForRejection(code: BackupRejectionCode): String = when (code) {
        BackupRejectionCode.INTEGRITY_CHECK_FAILED ->
            host.getString(R.string.backup_import_error_integrity)
        BackupRejectionCode.TOO_SMALL,
        BackupRejectionCode.INVALID_HEADER ->
            host.getString(R.string.backup_import_error_not_trama)
        BackupRejectionCode.UNSUPPORTED_KEY_VERSION ->
            host.getString(R.string.backup_import_error_unsupported)
        BackupRejectionCode.CORRUPT_CONTENT,
        BackupRejectionCode.MALFORMED_CONTENT ->
            host.getString(R.string.backup_import_error_corrupt)
        BackupRejectionCode.INVALID_MANIFEST,
        BackupRejectionCode.MODULE_VALIDATION_FAILED ->
            host.getString(R.string.backup_import_error_invalid_data)
    }

    private fun showImportError(message: String) {
        if (!host.isAdded) return
        MaterialAlertDialogBuilder(host.requireContext())
            .setTitle(R.string.backup_import_invalid_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showBusy(messageRes: Int) {
        hideBusy()
        if (!host.isAdded) return
        busyDialog = MaterialAlertDialogBuilder(host.requireContext())
            .setMessage(messageRes)
            .setCancelable(false)
            .show()
    }

    private fun hideBusy() {
        busyDialog?.dismiss()
        busyDialog = null
    }
}
