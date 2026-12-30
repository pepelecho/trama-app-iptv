package com.trama.trama.core.net.splitvpn

import android.content.SharedPreferences
import android.os.Build

/**
 * Preferencias propias del registro de destinos. Van en un `SharedPreferences` aparte y no en la
 * base de ajustes de Room: añadir una columna exigiría una migración de esquema para un interruptor
 * de diagnóstico. La conexión SMB y sus credenciales NO se guardan aquí: se reutiliza la
 * configuración SMB de las grabaciones (Opciones → Grabaciones).
 */
object SplitVpnPrefs {
    const val FILE = "split_vpn_destinations"
    const val KEY_ENABLED = "enabled"
    const val KEY_DEVICE = "device"
    const val KEY_FOLDER = "folder"
    const val DEFAULT_FOLDER = "trama-split-vpn"

    fun isEnabled(p: SharedPreferences): Boolean = p.getBoolean(KEY_ENABLED, false)

    fun folder(p: SharedPreferences): String =
        p.getString(KEY_FOLDER, null)?.takeIf { isSafeFolder(it) } ?: DEFAULT_FOLDER

    /** Nombre corto y seguro para nombres de fichero (`[a-z0-9-]`). */
    fun deviceName(p: SharedPreferences): String {
        val raw = p.getString(KEY_DEVICE, null) ?: Build.MODEL.orEmpty()
        return sanitizeDevice(raw)
    }

    fun sanitizeDevice(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifEmpty { "device" }

    private val SAFE_NAME = Regex("^[A-Za-z0-9._-]{1,64}$")

    /** Carpeta válida: solo letras, cifras, punto, guion y guion bajo, y no puede ser `.` ni `..`. */
    fun isSafeFolder(name: String): Boolean = SAFE_NAME.matches(name) && name != "." && name != ".."
}
