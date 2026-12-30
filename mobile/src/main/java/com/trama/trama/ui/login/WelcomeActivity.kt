package com.trama.trama.ui.login

import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import com.trama.trama.ui.common.TramaAppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.ui.playlist.wizard.PlaylistWizardActivity
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class WelcomeActivity : TramaAppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_welcome)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        startIntro()
    }

    private fun startIntro() {
        val tvWelcome = findViewById<android.widget.TextView>(R.id.tvWelcome)
        val text = "Trama"
        val primaryColor = ContextCompat.getColor(this, R.color.clr_primary)
        val secondaryColor = ContextCompat.getColor(this, R.color.clr_secondary)

        lifecycleScope.launch {
            try {
                delay(120)
                tvWelcome.setTextColor(primaryColor)
                for (i in text.indices) {
                    tvWelcome.text = text.substring(0, i + 1)
                    delay(120)
                }
                val spannable = SpannableString("Trama·")
                spannable.setSpan(
                    ForegroundColorSpan(primaryColor), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spannable.setSpan(
                    ForegroundColorSpan(secondaryColor), 5, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                tvWelcome.text = spannable
                delay(600)
                openWizard()
            } catch (e: Exception) {
                TramaLog.e("WelcomeActivity", "Error en la intro", e)
                openWizard()
            }
        }
    }

    private fun openWizard() {
        try {
            startActivity(
                PlaylistWizardActivity.newIntent(
                    context = this,
                    firstLaunch = true
                )
            )
        } catch (e: Exception) {
            TramaLog.e("WelcomeActivity", "Error al abrir el asistente", e)
        } finally {
            finish()
        }
    }
}
