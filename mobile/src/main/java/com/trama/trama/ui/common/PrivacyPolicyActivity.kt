package com.trama.trama.ui.common

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.KeyEvent
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isVisible
import com.trama.trama.databinding.ActivityPrivacyPolicyBinding

/**
 * Política de Privacidad a pantalla completa: una Activity propia, FUERA del menú de Opciones y
 * de su diálogo habitual (no un `Dialog` flotando sobre la pantalla anterior). Solo TV por ahora
 * (lanzada desde [com.trama.trama.ui.androidtv.options.TvOptionsLegalSection]); en móvil la
 * Privacidad sigue abriéndose en el navegador del sistema
 * ([com.trama.trama.ui.fragments.settings.LegalSettingsFragment] + [PrivacyPolicyLinks.open]).
 *
 * BACK: si dentro del propio sitio se ha navegado a otra página, retrocede ahí primero; si no,
 * cierra la Activity (comportamiento estándar, sin lógica propia de vuelta a Opciones).
 */
class PrivacyPolicyActivity : TramaAppCompatActivity() {

    private lateinit var binding: ActivityPrivacyPolicyBinding

    // JS y DOM storage: el editor moderno de Google Sites no renderiza nada sin ellos.
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPrivacyPolicyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val webView = binding.webPrivacyPolicy
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        // Red de seguridad además del scroll por defecto del WebView con el mando: no depender
        // solo de ese comportamiento interno, que varía entre versiones/fabricantes de Android TV.
        webView.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val amount = (webView.height * 0.5f).toInt()
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { webView.scrollBy(0, amount); true }
                KeyEvent.KEYCODE_DPAD_UP -> { webView.scrollBy(0, -amount); true }
                else -> false
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                binding.pbPrivacyLoading.isVisible = true
                binding.tvPrivacyLoadError.isVisible = false
                webView.isVisible = true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                binding.pbPrivacyLoading.isVisible = false
            }

            // Solo el documento principal cuenta como fallo real: un subrecurso roto (una fuente,
            // un script de analítica bloqueado...) no debe ocultar la página que sí cargó.
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                binding.pbPrivacyLoading.isVisible = false
                webView.isVisible = false
                binding.tvPrivacyLoadError.isVisible = true
            }
        }
        webView.loadUrl(PrivacyPolicyLinks.URL)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (webView.canGoBack()) webView.goBack() else finish()
                }
            }
        )
    }

    // El foco pedido en onCreate() no sirve de nada: cuando la ventana recibe foco de verdad,
    // Android hace su propia búsqueda de foco inicial y se lo lleva a otro lado (aquí, a ningún
    // sitio, porque no hay más candidatos focusables) -- de ahí que ↑/↓ no movieran la página.
    // onWindowFocusChanged() se dispara DESPUÉS de esa asignación automática, así que pedirlo
    // aquí es lo que de verdad se queda.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) binding.webPrivacyPolicy.requestFocus()
    }

    override fun onDestroy() {
        binding.webPrivacyPolicy.apply {
            stopLoading()
            destroy()
        }
        super.onDestroy()
    }
}
