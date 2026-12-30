package com.trama.trama.core.util

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Detecta una instalación nueva (incluida reinstalación tras desinstalar).
 * Usa un marcador en [Context.getNoBackupFilesDir] que no se restaura desde backup en la nube.
 */
object InstallSessionTracker {

    private const val SESSION_FILE = "install_session"

    enum class SessionResult {
        FRESH_INSTALL,
        EXISTING
    }

    fun ensureSession(context: Context): SessionResult {
        val appContext = context.applicationContext
        val installTime = readFirstInstallTime(appContext)
        val sessionFile = File(appContext.noBackupFilesDir, SESSION_FILE)

        if (sessionFile.exists()) {
            val storedInstallTime = sessionFile.readText().trim().toLongOrNull()
            if (storedInstallTime == installTime) {
                return SessionResult.EXISTING
            }
        }

        sessionFile.parentFile?.mkdirs()
        sessionFile.writeText(installTime.toString())
        return SessionResult.FRESH_INSTALL
    }

    private fun readFirstInstallTime(context: Context): Long {
        val packageManager = context.packageManager
        val packageName = context.packageName
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                packageName,
                android.content.pm.PackageManager.PackageInfoFlags.of(0)
            ).firstInstallTime
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).firstInstallTime
        }
    }
}
