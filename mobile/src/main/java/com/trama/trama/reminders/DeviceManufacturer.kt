package com.trama.trama.reminders

import android.os.Build

enum class OemProfile {
    GENERIC,
    XIAOMI,
    HUAWEI,
    OPPO,
    VIVO,
    SAMSUNG
}

object DeviceManufacturer {

    fun profile(): OemProfile {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        return when {
            manufacturer in XIAOMI_FAMILY || brand in XIAOMI_FAMILY -> OemProfile.XIAOMI
            manufacturer in HUAWEI_FAMILY || brand in HUAWEI_FAMILY -> OemProfile.HUAWEI
            manufacturer in OPPO_FAMILY || brand in OPPO_FAMILY -> OemProfile.OPPO
            manufacturer in VIVO_FAMILY || brand in VIVO_FAMILY -> OemProfile.VIVO
            manufacturer in SAMSUNG_FAMILY || brand in SAMSUNG_FAMILY -> OemProfile.SAMSUNG
            else -> OemProfile.GENERIC
        }
    }

    fun isAggressiveOem(): Boolean = profile() != OemProfile.GENERIC

    private val XIAOMI_FAMILY = setOf("xiaomi", "redmi", "poco")
    private val HUAWEI_FAMILY = setOf("huawei", "honor")
    private val OPPO_FAMILY = setOf("oppo", "realme", "oneplus")
    private val VIVO_FAMILY = setOf("vivo", "iqoo")
    private val SAMSUNG_FAMILY = setOf("samsung")
}
