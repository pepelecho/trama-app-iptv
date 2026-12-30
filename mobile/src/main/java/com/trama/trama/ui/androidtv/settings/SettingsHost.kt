package com.trama.trama.ui.androidtv.settings

import android.view.View
import androidx.fragment.app.FragmentManager
import com.trama.trama.ui.navigation.BackNavigationConsumer

/**
 * Contrato del contenedor de Opciones TV para abrir wizard/editor
 * sin acoplar las secciones hijas a [com.trama.trama.ui.fragments.SettingsFragment].
 */
interface SettingsHost : BackNavigationConsumer {
    fun openAddPlaylistWizard()
    fun openPlaylistEditor(playlistId: Long)
    fun overlayFragmentManager(): FragmentManager

    /** Reaplicar foco/selección tras expandir acordeones o cambiar contenido. */
    fun refreshTvSettingsFocus(preferredFocus: View? = null) {}
}
