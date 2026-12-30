package com.trama.trama.ui.common.extensions

import com.trama.trama.core.util.TextFormatter

fun String?.toDisplayText(fallback: String): String {
    return if (TextFormatter.isNullOrPlaceholder(this)) fallback else this!!
}
