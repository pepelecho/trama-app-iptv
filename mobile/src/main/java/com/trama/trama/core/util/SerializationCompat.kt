package com.trama.trama.core.util

import android.content.Intent
import android.os.Bundle
import androidx.core.content.IntentCompat
import androidx.core.os.BundleCompat

object SerializationCompat {

    fun <T : java.io.Serializable> Bundle.getSerializableCompat(key: String, clazz: Class<T>): T? =
        BundleCompat.getSerializable(this, key, clazz)

    fun <T : java.io.Serializable> Intent.getSerializableExtraCompat(key: String, clazz: Class<T>): T? =
        IntentCompat.getSerializableExtra(this, key, clazz)
}
