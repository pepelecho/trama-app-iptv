package com.trama.trama.core.net.splitvpn

import android.content.Context
import androidx.core.content.edit

/**
 * Las opciones del registro de destinos (split VPN, beta) que viajan en la copia de seguridad:
 * el interruptor y la carpeta del recurso SMB. El nombre del dispositivo NO entra: es propio de
 * cada aparato (identifica de quién es cada fichero de destinos) y copiarlo mezclaría dos.
 */
interface SplitVpnSettings {
    var enabled: Boolean
    var folder: String
}

/** Implementación sobre el fichero de preferencias del registro ([SplitVpnPrefs.FILE]). */
class PrefsSplitVpnSettings(context: Context) : SplitVpnSettings {
    private val prefs = context.applicationContext.getSharedPreferences(SplitVpnPrefs.FILE, Context.MODE_PRIVATE)

    override var enabled: Boolean
        get() = SplitVpnPrefs.isEnabled(prefs)
        set(value) = prefs.edit(commit = true) { putBoolean(SplitVpnPrefs.KEY_ENABLED, value) }

    override var folder: String
        get() = SplitVpnPrefs.folder(prefs)
        set(value) = prefs.edit(commit = true) { putString(SplitVpnPrefs.KEY_FOLDER, value) }
}
