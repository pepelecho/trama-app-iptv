package com.trama.trama.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.trama.trama.R

/**
 * Política de Privacidad publicada fuera de la app, en Google Sites — una única página, en
 * inglés, para todos los idiomas de la app.
 *
 * Móvil: se abre en el navegador del sistema ([open]) — casi todos los móviles tienen uno.
 * TV: pantalla completa propia con [PrivacyPolicyActivity] — muchas cajas de Android TV no
 * tienen ningún navegador instalado.
 */
object PrivacyPolicyLinks {

    const val URL = "https://sites.google.com/view/trama-iptv-player/english"

    /** Abre la política de privacidad en el navegador del sistema (solo móvil; en TV se usa
     *  [PrivacyPolicyActivity]). Aviso en vez de crash si no hay ningún navegador instalado. */
    fun open(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(URL))
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.legal_privacy_no_browser, Toast.LENGTH_LONG).show()
        }
    }
}
