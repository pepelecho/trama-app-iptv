package com.trama.trama.recording

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

object RecordingStoragePermissionHelper {

    fun requiresRuntimePermission(): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2

    fun permissions(): Array<String> = when {
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P ->
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2 ->
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        else -> emptyArray()
    }

    fun hasPermission(context: Context): Boolean {
        if (!requiresRuntimePermission()) return true
        return permissions().all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun openAppSettings(context: Context) {
        // Carpeta interna por ruta (Android TV) sin "Acceso a todos los archivos": la pantalla
        // útil es la de ese permiso, no la ficha de la app.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !LocalStorageAccess.hasAccess(context)) {
            LocalStorageAccess.settingsIntent(context)?.let { intent ->
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
        }
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
