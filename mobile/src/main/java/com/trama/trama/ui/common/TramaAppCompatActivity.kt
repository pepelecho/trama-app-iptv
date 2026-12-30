package com.trama.trama.ui.common

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import com.trama.trama.core.util.AppLocale

abstract class TramaAppCompatActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrapContext(newBase))
    }
}
