package com.trama.trama.data.local.model

/**
 * Valores por defecto de reproducción según plataforma.
 * [MOBILE] está activo; [ANDROID_TV] es plantilla para implementar más adelante.
 */
object PlaybackPlatformDefaults {

    data class Snapshot(
        val playbackBufferMode: PlaybackBufferMode = PlaybackBufferMode.MEDIUM,
        // V-6: Media3 es el reproductor por defecto para instalaciones nuevas (móvil y TV). Los
        // usuarios existentes conservan su valor persistido ('ffmpeg' -> LibVLC); esto solo aplica
        // cuando NO hay fila de configuración previa (ver UserSettingsStore.ensureMigrated).
        val playerEngineType: PlayerEngineType = PlayerEngineType.MEDIA3,
        val videoRenderEngine: VideoRenderEngine = VideoRenderEngine.SURFACE_VIEW,
        val videoDecoderMode: VideoDecoderMode = VideoDecoderMode.SOFTWARE,
        val audioDecoderMode: AudioDecoderMode = AudioDecoderMode.SOFTWARE,
        val networkTimeoutMode: NetworkTimeoutMode = NetworkTimeoutMode.FAST,
        val externalPlayerMode: ExternalPlayerMode = ExternalPlayerMode.NO,
        val keepScreenOn: Boolean = true,
        val autoRetryChannels: Boolean = true,
        val liveReconnectMaxAttempts: Int = DEFAULT_RETRY_ATTEMPTS
    )

    /** Valores por defecto para móvil y tablet táctil. */
    val MOBILE = Snapshot()

    /** Valores por defecto para Android TV: decodificadores de vídeo y audio por hardware. */
    val ANDROID_TV = Snapshot(
        videoDecoderMode = VideoDecoderMode.HARDWARE,
        audioDecoderMode = AudioDecoderMode.HARDWARE
    )

    const val DEFAULT_RETRY_ATTEMPTS = 3
    const val MIN_RETRY_ATTEMPTS = 1
    const val MAX_RETRY_ATTEMPTS = 10

    fun applyTo(config: AppConfig, snapshot: Snapshot = MOBILE): AppConfig = config.copy(
        playbackBufferMode = snapshot.playbackBufferMode,
        playerEngineType = snapshot.playerEngineType,
        videoRenderEngine = snapshot.videoRenderEngine,
        videoDecoderMode = snapshot.videoDecoderMode,
        audioDecoderMode = snapshot.audioDecoderMode,
        networkTimeoutMode = snapshot.networkTimeoutMode,
        externalPlayerMode = snapshot.externalPlayerMode,
        keepScreenOn = snapshot.keepScreenOn,
        autoRetryChannels = snapshot.autoRetryChannels,
        liveReconnectMaxAttempts = snapshot.liveReconnectMaxAttempts
    )
}
