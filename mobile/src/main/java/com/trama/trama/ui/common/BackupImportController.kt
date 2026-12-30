package com.trama.trama.ui.common

import android.content.Intent
import android.net.Uri
import android.os.Process
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.backup.pipeline.BackupReadResult
import com.trama.trama.backup.pipeline.BackupRejectionCode
import com.trama.trama.core.util.AppLocale
import com.trama.trama.recording.LocalStorageAccess
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.recording.RecordingSmbConfig
import com.trama.trama.data.repository.toRecordingConfig
import com.trama.trama.ui.filemanager.FileManagerDialog
import com.trama.trama.ui.filemanager.FileManagerResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Importar / restaurar un backup desde cualquier pantalla (hoy: el primer paso del asistente de
 * listas). Mismo flujo que Ajustes > General: elegir origen (archivo o SMB), validar, confirmar,
 * restaurar y reiniciar la app.
 *
 * Crear en la inicialización del fragment (registra un lanzador de resultados, que debe existir
 * antes de que el fragment llegue a STARTED).
 */
class BackupImportController(private val fragment: Fragment) {

    private var busyDialog: AlertDialog? = null

    private val openBackupDocumentLauncher = fragment.registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) importBackupFromUri(uri) }

    fun start() {
        if (AppLocale.isTelevision(fragment.requireContext())) {
            startTv()
            return
        }
        showImportSourceChooser()
    }

    // ---------------------------------------------------------------------------------------------
    // Android TV: no existe el selector de documentos del sistema. El origen local usa el navegador
    // de archivos propio (con el permiso «Acceso a todos los archivos») y SMB el selector SMB, con
    // los datos del servidor guardados o, si no hay ninguno (primer arranque), pidiéndolos aquí.
    // ---------------------------------------------------------------------------------------------

    private fun startTv() {
        if (!fragment.isAdded) return
        openFileManager(includeLocal = true)
    }

    /**
     * Gestor de archivos único. TV: local + servidores SMB. Móvil: solo servidores SMB (el
     * almacenamiento local usa el selector de documentos del sistema). Un servidor añadido aquí
     * queda guardado aunque después no se llegue a elegir el archivo.
     */
    private fun openFileManager(includeLocal: Boolean) {
        val activity = fragment.activity ?: return
        val container = fragment.requireAppContainer()
        FileManagerDialog.show(
            context = fragment.requireContext(),
            lifecycleOwner = fragment.viewLifecycleOwner,
            request = FileManagerDialog.Request(
                title = fragment.getString(R.string.dialog_smb_file_picker_title),
                mode = FileManagerDialog.Mode.PICK_FILE,
                includeLocal = includeLocal,
                fileFilter = { name -> name.endsWith(".trama", ignoreCase = true) },
                beforeLocal = { LocalStorageAccess.promptIfNeeded(activity) }
            ),
            smbClient = container.recordingSmbClient,
            servers = container.smbServerRepository
        ) { result ->
            when (result) {
                is FileManagerResult.Local -> importFromLocalPath(result.path)
                is FileManagerResult.Smb -> importBackupFromSmb(result.server.toRecordingConfig(), result.relativePath)
            }
        }
    }

    private fun importFromLocalPath(path: String) {
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy)
            val bytes = runCatching {
                withContext(Dispatchers.IO) { java.io.File(path).readBytes() }
            }.getOrNull()
            if (bytes == null) {
                hideBusy()
                showImportError(fragment.getString(R.string.backup_import_error_read))
                return@launch
            }
            processImportedBytes(bytes)
        }
    }

    /** Cierra el diálogo de espera si la vista se destruye con él abierto. */
    fun dismiss() = hideBusy()

    private fun showImportSourceChooser() {
        if (!fragment.isAdded) return
        TramaDialog.showChoice(
            context = fragment.requireContext(),
            title = fragment.getString(R.string.backup_import_choose_source_title),
            options = listOf(
                fragment.getString(R.string.backup_import_source_file),
                fragment.getString(R.string.backup_import_source_smb)
            )
        ) { which ->
            if (which == 0) openBackupDocumentLauncher.launch(arrayOf("*/*")) else openFileManager(includeLocal = false)
        }
    }

    private fun importBackupFromSmb(smbConfig: RecordingSmbConfig, relativePath: String) {
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy)
            val container = fragment.requireAppContainer()
            val bytes = withContext(Dispatchers.IO) {
                container.backupSmbFileReader.read(smbConfig, relativePath)
            }.getOrNull()
            if (bytes == null) {
                hideBusy()
                showImportError(fragment.getString(R.string.backup_import_error_read))
                return@launch
            }
            processImportedBytes(bytes)
        }
    }

    private fun importBackupFromUri(uri: Uri) {
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy)
            val bytes = runCatching {
                withContext(Dispatchers.IO) {
                    fragment.requireContext().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("No se pudo abrir el archivo seleccionado")
                }
            }.getOrNull()
            if (bytes == null) {
                hideBusy()
                showImportError(fragment.getString(R.string.backup_import_error_read))
                return@launch
            }
            processImportedBytes(bytes)
        }
    }

    private suspend fun processImportedBytes(bytes: ByteArray) {
        val container = fragment.requireAppContainer()
        val result = withContext(Dispatchers.Default) { container.backupManager.readBackup(bytes) }
        hideBusy()
        when (result) {
            is BackupReadResult.Rejected -> showImportError(messageForRejection(result.code))
            is BackupReadResult.Success -> confirmAndRestore(result)
        }
    }

    private fun confirmAndRestore(result: BackupReadResult.Success) {
        if (!fragment.isAdded) return
        if (AppLocale.isTelevision(fragment.requireContext())) {
            TvSettingsChoiceDialog.show(
                context = fragment.requireContext(),
                title = fragment.getString(R.string.backup_import_confirm_title),
                options = listOf(
                    fragment.getString(android.R.string.cancel),
                    fragment.getString(R.string.backup_import_confirm_positive)
                ),
                onSelected = { which -> if (which == 1) performRestore(result) }
            )
            return
        }
        TramaDialog.show(
            context = fragment.requireContext(),
            title = fragment.getString(R.string.backup_import_confirm_title),
            message = fragment.getString(R.string.backup_import_confirm_message),
            positiveText = fragment.getString(R.string.backup_import_confirm_positive),
            negativeText = fragment.getString(android.R.string.cancel),
            cancelable = false
        ) { performRestore(result) }
    }

    private fun performRestore(result: BackupReadResult.Success) {
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            showBusy(R.string.backup_import_busy_restoring)
            val container = fragment.requireAppContainer()
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val staleCatalogPlaylistIds = container.backupManager.restoreBackup(result.moduleData)
                    if (staleCatalogPlaylistIds.isNotEmpty()) {
                        // Mismas purgas que en Ajustes: tras restaurar `playlists` los ids pueden
                        // reutilizarse y las cachés de catálogo/categorías/detalle/Inicio quedan obsoletas.
                        container.catalogIngestionService.clearPlaylistsCatalog(staleCatalogPlaylistIds)
                        container.playlistRepository.clearCategoriesFor(staleCatalogPlaylistIds)
                        staleCatalogPlaylistIds.forEach { container.catalogDetailRepository.clearPersistedCache(it) }
                        container.homeCarouselRepository.clearCache()
                        container.homeTmdbRepository.invalidateCache()
                    }
                }
            }
            outcome.onSuccess {
                restartApp()
            }.onFailure {
                hideBusy()
                if (fragment.isAdded) {
                    Toast.makeText(fragment.requireContext(), R.string.backup_import_restore_error, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun restartApp() {
        val activity = fragment.activity ?: return
        val launchIntent = (if (AppLocale.isTelevision(activity)) AppLocale.createPlatformLaunchIntent(activity) else null)
            ?: activity.packageManager.getLaunchIntentForPackage(activity.packageName) ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(launchIntent)
        activity.finishAffinity()
        Process.killProcess(Process.myPid())
    }

    private fun messageForRejection(code: BackupRejectionCode): String = fragment.getString(
        when (code) {
            BackupRejectionCode.INTEGRITY_CHECK_FAILED -> R.string.backup_import_error_integrity
            BackupRejectionCode.TOO_SMALL,
            BackupRejectionCode.INVALID_HEADER -> R.string.backup_import_error_not_trama
            BackupRejectionCode.UNSUPPORTED_KEY_VERSION -> R.string.backup_import_error_unsupported
            BackupRejectionCode.CORRUPT_CONTENT,
            BackupRejectionCode.MALFORMED_CONTENT -> R.string.backup_import_error_corrupt
            BackupRejectionCode.INVALID_MANIFEST,
            BackupRejectionCode.MODULE_VALIDATION_FAILED -> R.string.backup_import_error_invalid_data
        }
    )

    private fun showImportError(message: String) {
        if (!fragment.isAdded) return
        TramaDialog.show(
            context = fragment.requireContext(),
            title = fragment.getString(R.string.backup_import_invalid_title),
            message = message,
            positiveText = fragment.getString(android.R.string.ok)
        )
    }

    private fun showBusy(messageRes: Int) {
        hideBusy()
        if (!fragment.isAdded) return
        busyDialog = TramaDialog.showBusy(fragment.requireContext(), fragment.getString(messageRes))
    }

    private fun hideBusy() {
        busyDialog?.dismiss()
        busyDialog = null
    }
}
