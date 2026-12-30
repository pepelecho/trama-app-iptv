package com.trama.trama.recording

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.core.net.toUri
import com.trama.trama.R
import com.trama.trama.ui.androidtv.options.TvOptionsConfirmDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Almacenamiento local del dispositivo por RUTAS de archivo (`java.io.File`), la alternativa al
 * selector de documentos del sistema (SAF) que en Android TV no existe (en el Google TV Streamer
 * `ACTION_OPEN_DOCUMENT_TREE` resuelve a un stub vacío). Con scoped storage (Android 11+) leer y
 * escribir carpetas arbitrarias exige "Acceso a todos los archivos" (`MANAGE_EXTERNAL_STORAGE`),
 * cuya pantalla sí existe en TV Settings (`AllFilesAccessActivity`). Por debajo de Android 11 vale
 * el permiso de almacenamiento clásico ([RecordingStoragePermissionHelper]).
 *
 * Lo usan las Opciones de TV para la carpeta de grabación interna y para respaldar/restaurar en
 * el propio dispositivo. Móvil sigue con SAF, sin cambios.
 */
object LocalStorageAccess {

    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            RecordingStoragePermissionHelper.hasPermission(context)
        }

    fun settingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val perApp = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            "package:${context.packageName}".toUri()
        )
        if (perApp.resolveActivity(context.packageManager) != null) return perApp
        return Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            .takeIf { it.resolveActivity(context.packageManager) != null }
    }

    /**
     * Si falta el acceso, lo explica con el diálogo TV y ofrece abrir los ajustes del sistema.
     * Devuelve `true` si ya se puede usar el almacenamiento.
     */
    fun promptIfNeeded(activity: Activity): Boolean {
        if (hasAccess(activity)) return true
        val intent = settingsIntent(activity)
        TvOptionsConfirmDialog.show(
            context = activity,
            title = activity.getString(R.string.tv_storage_permission_title),
            message = activity.getString(R.string.tv_storage_permission_message),
            negativeLabel = activity.getString(R.string.reminder_reliability_later_button),
            positiveLabel = activity.getString(R.string.recording_storage_open_settings)
        ) {
            val target = intent ?: Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${activity.packageName}".toUri()
            )
            runCatching { activity.startActivity(target) }
        }
        return false
    }

    /** Volúmenes montados (interno + USB/SD), con el nombre que muestra el sistema. */
    fun mountedVolumes(context: Context): List<FileBrowserDialog.Entry> {
        val manager = context.getSystemService(StorageManager::class.java)
        val volumes = manager?.storageVolumes.orEmpty()
            .filter { it.state == Environment.MEDIA_MOUNTED }
            .mapNotNull { volume ->
                val directory = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    volume.directory
                } else if (volume.isPrimary) {
                    @Suppress("DEPRECATION")
                    Environment.getExternalStorageDirectory()
                } else {
                    volume.uuid?.let { File("/storage/$it") }
                }
                directory?.takeIf { it.isDirectory }?.let { dir ->
                    FileBrowserDialog.Entry(
                        name = volume.getDescription(context).orEmpty().ifBlank { dir.name },
                        path = dir.absolutePath,
                        isDirectory = true
                    )
                }
            }
        if (volumes.isNotEmpty()) return volumes
        @Suppress("DEPRECATION")
        val fallback = Environment.getExternalStorageDirectory()
        return listOf(FileBrowserDialog.Entry(fallback.name, fallback.absolutePath, isDirectory = true))
    }
}

/**
 * Fuente local para [FileBrowserDialog]: la ruta `""` es la lista de volúmenes (si hay más de
 * uno); con un solo volumen se arranca directamente en su raíz.
 */
class LocalFileSource(private val context: Context) : FileBrowserDialog.Source {

    private val volumes: List<FileBrowserDialog.Entry> = LocalStorageAccess.mountedVolumes(context)

    override val rootPath: String = if (volumes.size == 1) volumes.first().path else ""

    override suspend fun list(path: String): Result<List<FileBrowserDialog.Entry>> = withContext(Dispatchers.IO) {
        if (path.isBlank()) return@withContext Result.success(volumes)
        runCatching {
            val children = File(path).listFiles()
                ?: throw IllegalStateException(context.getString(R.string.recording_storage_error_unknown))
            children
                .filter { !it.name.startsWith(".") }
                .map { FileBrowserDialog.Entry(name = it.name, path = it.absolutePath, isDirectory = it.isDirectory) }
                .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        }
    }

    override fun parent(path: String): String? {
        if (path.isBlank()) return null
        if (volumes.any { it.path == path }) return if (volumes.size > 1) "" else null
        return File(path).parent
    }

    override fun displayPath(path: String): String =
        if (path.isBlank()) context.getString(R.string.file_browser_local_roots) else path
}
