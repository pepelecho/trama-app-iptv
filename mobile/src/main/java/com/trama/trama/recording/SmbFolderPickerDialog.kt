package com.trama.trama.recording

import android.content.Context
import androidx.lifecycle.LifecycleOwner
import com.trama.trama.R

/** Selector de carpeta de un recurso SMB: envoltorio de [FileBrowserDialog] con [SmbFileSource]. */
object SmbFolderPickerDialog {

    fun show(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        smbClient: RecordingSmbClient,
        config: RecordingSmbConfig,
        onFolderSelected: (String) -> Unit
    ) {
        FileBrowserDialog.show(
            context = context,
            lifecycleOwner = lifecycleOwner,
            title = context.getString(R.string.dialog_smb_folder_picker_title),
            mode = FileBrowserDialog.Mode.PICK_FOLDER,
            source = SmbFileSource(smbClient, config),
            onPicked = onFolderSelected
        )
    }
}

/** Recorre un recurso SMB con rutas relativas al recurso compartido (como siempre hizo el cliente). */
class SmbFileSource(
    private val smbClient: RecordingSmbClient,
    private val config: RecordingSmbConfig
) : FileBrowserDialog.Source {

    override val rootPath: String = ""

    override suspend fun list(path: String): Result<List<FileBrowserDialog.Entry>> =
        smbClient.listEntries(config, path).map { entries ->
            entries.map { FileBrowserDialog.Entry(name = it.name, path = it.path, isDirectory = it.isDirectory) }
        }

    override fun parent(path: String): String? = RecordingSmbClient.parentPath(path)

    override fun displayPath(path: String): String {
        val base = "\\\\${config.host}\\${config.share}"
        val normalized = RecordingSmbClient.normalizePath(path)
        return if (normalized.isBlank()) base else "$base\\$normalized"
    }
}
