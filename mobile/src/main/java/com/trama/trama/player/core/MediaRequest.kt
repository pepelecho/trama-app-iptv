package com.trama.trama.player.core

data class MediaRequest(
    val url: String,
    val userAgent: String? = null,
    val title: String? = null,
    val isLive: Boolean = false,
    /**
     * `true` para catch-up / timeshift: la ventana temporal ya viene acotada en la URL
     * (`&start=&duration=`), el motor debe LEER LINEALMENTE y no intentar seeks HTTP.
     * `isLive` es `false` en catch-up (para que el resume/seek de Trama funcione), así que este
     * flag es lo que distingue catch-up de un VOD de película/serie (que sí es seekable).
     */
    val isCatchup: Boolean = false,
    val startPositionMs: Long = 0L,
    /** Clave de [com.trama.trama.data.local.ChannelOptionsStore] (Opciones de canal), no el channelId de catálogo. */
    val channelOptionsKey: String = ""
)
