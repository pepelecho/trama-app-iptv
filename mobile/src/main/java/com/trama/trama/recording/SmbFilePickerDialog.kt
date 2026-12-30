package com.trama.trama.recording

import android.content.Context
import androidx.lifecycle.LifecycleOwner
import com.trama.trama.R

/**
 * Elegir un ARCHIVO navegando por un recurso SMB (hoy lo usa la restauración de copias de
 * seguridad). Envoltorio de [FileBrowserDialog] con [SmbFileSource].
 */
object SmbFilePickerDialog {

    fun show(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        smbClient: RecordingSmbClient,
        config: RecordingSmbConfig,
        onFileSelected: (String) -> Unit
    ) {
        FileBrowserDialog.show(
            context = context,
            lifecycleOwner = lifecycleOwner,
            title = context.getString(R.string.dialog_smb_file_picker_title),
            mode = FileBrowserDialog.Mode.PICK_FILE,
            source = SmbFileSource(smbClient, config),
            onPicked = onFileSelected
        )
    }
}
