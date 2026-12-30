package com.trama.trama.data.local.model

/**
 * "Volver a pedir el PIN cuando" (Control parental): cuánto dura la autorización obtenida al
 * introducir el PIN para un canal protegido. Es configuración permanente; la autorización en sí
 * vive solo en memoria (ver [com.trama.trama.parental.ParentalControlSession]).
 */
enum class ParentalPinRepeatMode(val storageValue: String) {
    /** El PIN vale mientras se encadenen canales protegidos; al pasar a uno desprotegido caduca. */
    ON_UNPROTECTED_CHANNEL("on_unprotected_channel"),
    /** Una vez introducido, vale para toda la sesión (hasta cerrar la aplicación). */
    NEVER_IN_SESSION("never_in_session"),
    /** Cada canal protegido pide el PIN, aunque se acabe de introducir para otro. */
    ALWAYS("always");

    companion object {
        val DEFAULT = ON_UNPROTECTED_CHANNEL

        fun fromStorage(value: String?): ParentalPinRepeatMode =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT
    }
}
