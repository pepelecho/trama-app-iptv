@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.trama.trama.player.iptv.debug

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.trama.trama.TramaApplication
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.VideoRenderEngine
import com.trama.trama.player.core.MediaRequest
import com.trama.trama.player.core.PlayerEvent
import com.trama.trama.core.util.PlaylistUserAgent
import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.iptv.IptvPlaybackEngine
import com.trama.trama.player.iptv.video.VideoDecoderPreference
import android.os.SystemClock

/**
 * Harness de depuración de la **Fase 3** — SOLO en builds debug (`src/debug/`, nunca en release).
 *
 * Reproduce una URL (HLS o MPEG-TS) con [IptvPlaybackEngine] **directamente**: sin `PlayerManager`,
 * sin `PlayerActivity`/`VodPlayerActivity`, sin OSD, sin D-pad, sin `PlayerView`.
 *
 * La superficie (`SurfaceView` vs `TextureView`) se elige según el ajuste **existente**
 * `AppConfig.videoRenderEngine` — no hay selector nuevo ni abstracción paralela.
 *
 * ```
 * adb shell am start -n com.trama.trama/com.trama.trama.player.iptv.debug.IptvPlaybackDebugActivity \
 *   -e url "http://<tu-stream>"
 * ```
 * Sin el extra `url` usa un HLS público de prueba (Apple bip-bop).
 */
class IptvPlaybackDebugActivity : Activity() {

    private var engine: IptvPlaybackEngine? = null
    private lateinit var status: TextView
    private lateinit var url: String
    private lateinit var renderEngine: VideoRenderEngine
    private var videoDecoderPreference: VideoDecoderPreference = VideoDecoderPreference.AUTO

    // Auditoría CATCH-UP: cronómetro + snapshots del estado del reproductor.
    private var t0Ms = 0L
    private var firstReadyMs = -1L
    private var firstVoutMs = -1L

    // SUB-3 DIAG temporal
    private var subSelectSpec: String? = null
    private var subSelected = false
    private var subDelaySeq: List<Long> = emptyList()
    private var subDelayStepMs = 12_000L
    private var subDelayIndex = 0
    private lateinit var hud: TextView
    private var hudBuildId = "?"
    private var hudDelayMs = 0L
    private var hudTrackMimes = "?"
    private var hudDelayDecoderMime = "(n/a: delay en MediaSource)"
    private var audioCycle = -1
    private var videoCycle = -1
    private var hudCue = "—"
    private var hudLastVisibleCue = "—"
    private val hudTicker = Handler(Looper.getMainLooper())
    private val hudTickRunnable = object : Runnable {
        override fun run() { renderHud(); hudTicker.postDelayed(this, 500L) }
    }
    private val subDelayHandler = Handler(Looper.getMainLooper())
    private val subDelayRunnable = object : Runnable {
        override fun run() {
            val e = engine ?: return
            if (subDelaySeq.isEmpty()) return
            val v = subDelaySeq[subDelayIndex % subDelaySeq.size]
            subDelayIndex++
            val t = SystemClock.elapsedRealtime() - t0Ms
            TramaLog.d(AUDIT_TAG, "t+${t}ms  SUBDELAY_TEST #$subDelayIndex  UI=${v}ms -> engine.setSubtitleDelayMs")
            e.setSubtitleDelayMs(v)
            TramaLog.d(AUDIT_TAG, "t+${t}ms  SUBDELAY_TEST engine.getSubtitleDelayMs=${e.getSubtitleDelayMs()}ms")
            subDelayHandler.postDelayed(this, subDelayStepMs)
        }
    }
    private val auditHandler = Handler(Looper.getMainLooper())
    private var auditTicks = 0
    private val auditRunnable = object : Runnable {
        override fun run() {
            logAuditSnapshot()
            if (++auditTicks < AUDIT_MAX_TICKS) auditHandler.postDelayed(this, AUDIT_TICK_MS)
        }
    }

    // HDR-1: sondeo del modo HDR del display (hdrSdrRatio) contra la misma línea temporal del motor.
    private val hdrPollHandler = Handler(Looper.getMainLooper())
    private var lastHdrRatioBucket = Float.NaN
    private var hdrPolls = 0
    private val hdrPollRunnable = object : Runnable {
        override fun run() {
            pollDisplayHdr()
            if (++hdrPolls < HDR_POLL_MAX) hdrPollHandler.postDelayed(this, HDR_POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val config: AppConfig =
            TramaApplication.from(this).container.configRepository.configState.value
        renderEngine = config.videoRenderEngine
        url = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() } ?: DEFAULT_HLS

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        // FASE 2F (debug): -e glView true -> VideoDecoderGLSurfaceView (ruta GL para FFmpeg:
        // la GPU hace YUV->RGB + escalado; el renderer entrega el buffer en modo YUV, sin
        // ANativeWindow_lock por frame en el hilo de playback). Solo tiene sentido con FFmpeg.
        val useGlView = intent.getStringExtra("glView")?.lowercase() in setOf("true", "1", "yes")
        val videoView: View = when {
            useGlView -> androidx.media3.exoplayer.video.VideoDecoderGLSurfaceView(this)
            renderEngine == VideoRenderEngine.TEXTURE_VIEW -> TextureView(this)
            else -> SurfaceView(this)
        }
        root.addView(
            videoView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0xAA000000.toInt())
            textSize = 12f
            setPadding(28, 28, 28, 28)
        }
        root.addView(
            status,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        setContentView(root)

        val engine = IptvPlaybackEngine(
            context = this,
            configProvider = {
                TramaApplication.from(this).container.configRepository.configState.value
            },
            channelPlaybackPrefsStore =
                TramaApplication.from(this).container.channelPlaybackPrefsStore,
        )
        this.engine = engine
        engine.addListener { event -> runOnUiThread { onEngineEvent(event) } }

        // V-4/V-5 (debug): -e videoDecoder auto|hw|sw|ffmpeg → fuerza la ruta de decodificación.
        // Sin el extra NO se llama a setVideoDecoderPreference → el motor lee el ajuste
        // `videoDecoderMode` como en la app real.
        when (intent.getStringExtra(EXTRA_VIDEO_DECODER)?.lowercase()) {
            "auto" -> VideoDecoderPreference.AUTO
            "hw" -> VideoDecoderPreference.HARDWARE
            "sw" -> VideoDecoderPreference.SOFTWARE
            "ffmpeg" -> VideoDecoderPreference.FORCE_FFMPEG
            else -> null
        }?.let {
            videoDecoderPreference = it
            engine.setVideoDecoderPreference(it)
        }

        // V-5.1 (debug): -e simNoSwCodec true → simula "sin SW MediaCodec" para probar HW → FFmpeg.
        val simNoSwCodec = intent.getStringExtra(EXTRA_SIM_NO_SW_CODEC)?.lowercase() in setOf("true", "1", "yes")
        engine.setDebugSimulateNoMediaCodecSw(simNoSwCodec)

        // debug: -e simNoFfmpeg true → fuerza el SW MediaCodec de referencia (c2.android.*),
        // p. ej. con -e videoDecoder sw para comparar c2.android vs FFmpeg en el mismo canal.
        val simNoFfmpeg = intent.getStringExtra(EXTRA_SIM_NO_FFMPEG)?.lowercase() in setOf("true", "1", "yes")
        engine.setDebugSimulateNoFfmpeg(simNoFfmpeg)

        // FASE 2F — perillas del FfmpegVideoRenderer para el A/B de pacing.
        //   -e pacingSleep off      → desactiva la espera de pacing
        //   -e lateTolMs <n>        → umbral de descarte "frame tarde" (base 30)
        androidx.media3.decoder.ffmpeg.FfmpegVideoRenderer.EXPERIMENT_DISABLE_SLEEP =
            intent.getStringExtra("pacingSleep")?.lowercase() in setOf("off", "false", "0", "no")
        intent.getStringExtra("lateTolMs")?.toLongOrNull()?.let {
            androidx.media3.decoder.ffmpeg.FfmpegVideoRenderer.EXPERIMENT_LATE_TOLERANCE_US = it * 1000L
        }
        androidx.media3.decoder.ffmpeg.FfmpegVideoRenderer.EXPERIMENT_THREADS =
            intent.getStringExtra("ffThreads")?.toIntOrNull() ?: 0

        // FASE 2 — A/B prioridad del hilo SimpleDecoder que ejecuta FFmpeg decode (threads=1).
        //   -e ffDecodePrio low  → baja la prioridad de ese hilo a THREAD_PRIORITY_DEFAULT
        androidx.media3.decoder.ffmpeg.FfmpegVideoDecoder.EXPERIMENT_LOWER_DECODE_THREAD_PRIORITY =
            intent.getStringExtra("ffDecodePrio")?.lowercase() in setOf("low", "default", "1", "yes")

        when (videoView) {
            is SurfaceView -> engine.attachVideoOutput(videoView)
            is TextureView -> engine.attachVideoOutput(videoView)
        }

        // SUB-3 DIAG temporal: overlay de subtítulos Media3 + HUD de verificación visual.
        //   -e selectSub first|<n>      → activa una pista de texto al detectarse
        //   -e subDelayMs <n>           → delay inicial de subtítulos (ms)
        //   -e subDelaySeq "0,10000,-10000,0"  -e subDelayStepMs 15000  → ciclo automático
        //   D-pad: ←/→ = ∓1000 ms · ↑/↓ = ±10000 ms · OK/CENTER = 0 · teclas 1/2/3/4 = 0/+10000/-10000/+30000
        val subView = androidx.media3.ui.SubtitleView(this).apply {
            setUserDefaultStyle(); setUserDefaultTextSize()
        }
        root.addView(
            subView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            ),
        )
        engine.attachSubtitleOutput(subView)

        hud = TextView(this).apply {
            setTextColor(Color.YELLOW)
            setBackgroundColor(0xCC000000.toInt())
            textSize = 16f
            setPadding(28, 28, 28, 28)
            isFocusableInTouchMode = true
            isFocusable = true
        }
        root.addView(
            hud,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        hud.requestFocus()
        hudBuildId = runCatching {
            val f = java.io.File(applicationInfo.sourceDir)
            java.text.SimpleDateFormat("MMdd-HH:mm:ss", java.util.Locale.US).format(java.util.Date(f.lastModified()))
        }.getOrDefault("?")

        subSelectSpec = intent.getStringExtra("selectSub")?.lowercase()?.takeIf { it.isNotBlank() }
        hudDelayMs = intent.getStringExtra("subDelayMs")?.toLongOrNull() ?: 0L
        intent.getStringExtra("subDelaySeq")
            ?.split(',')?.mapNotNull { it.trim().toLongOrNull() }
            ?.takeIf { it.isNotEmpty() }
            ?.let { seq ->
                subDelaySeq = seq
                subDelayStepMs = intent.getStringExtra("subDelayStepMs")?.toLongOrNull() ?: 12_000L
            }

        // Enganches de diagnóstico → HUD (SUB-3 DIAG temporal).
        engine.subTrackDiag = { mimes -> runOnUiThread { hudTrackMimes = mimes; renderHud() } }
        engine.subDelayDiag = { posMs, delayMs, presMs, text ->
            runOnUiThread {
                hudCue = "\"${text ?: "—"}\"  origMs=${presMs - delayMs}  efMs=$presMs  posMs=$posMs  Δ=${posMs - presMs}"
                if (text != null) hudLastVisibleCue = text
                renderHud()
            }
        }
        hudTicker.postDelayed(hudTickRunnable, 500L)

        // Auditoría: -e mode live|catchup|vod  → fija isLive/isCatchup como la ruta real.
        val mode = intent.getStringExtra(EXTRA_MODE)?.lowercase() ?: "live"
        val (isLive, isCatchup) = when (mode) {
            "catchup" -> false to true
            "vod" -> false to false
            else -> true to false
        }

        // Auditoría: -e httpProbe true  → sonda HTTP independiente (2 UAs) ANTES de tocar Media3.
        if (intent.getStringExtra(EXTRA_HTTP_PROBE)?.lowercase() in setOf("true", "1", "yes")) {
            HttpAuditProbe.run(url, PlaylistUserAgent.MEDIA3_FALLBACK, "range-media3ua")
            HttpAuditProbe.runNoRange(url, PlaylistUserAgent.MEDIA3_FALLBACK, "norange-media3ua")
        }

        TramaLog.d(
            AUDIT_TAG,
            "START mode=$mode isLive=$isLive isCatchup=$isCatchup decoder=$videoDecoderPreference " +
                "surface=${renderEngine.storageValue} url=$url"
        )
        render("setMedia… (mode=$mode)")
        engine.markHdr("displayHdrCaps", describeDisplayHdr())
        t0Ms = SystemClock.elapsedRealtime()
        val startMs = intent.getStringExtra("startMs")?.toLongOrNull() ?: 0L // SUB-3 DIAG temporal
        engine.setMedia(
            MediaRequest(
                url = url, isLive = isLive, isCatchup = isCatchup, title = "iptv-debug",
                startPositionMs = startMs,
            ),
            url
        )
        engine.play()
        if (hudDelayMs != 0L) engine.setSubtitleDelayMs(hudDelayMs) // SUB-3 DIAG temporal
        renderHud()

        // Auditoría zapping: -e zapUrls "u1,u2,u3" -e zapIntervalMs 2000 → zap automático entre
        // canales cada N ms (repite en bucle), para reproducir el bug de "los últimos canales
        // se traban" por el límite de 1 conexión del panel.
        intent.getStringExtra(EXTRA_ZAP_URLS)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }
            ?.let { zapList ->
                val intervalMs = intent.getStringExtra(EXTRA_ZAP_INTERVAL_MS)?.toLongOrNull() ?: 2_000L
                startAutoZap(engine, zapList, intervalMs, isLive, isCatchup)
            }

        registerHdrRatioListener()
        hdrPollHandler.postDelayed(hdrPollRunnable, HDR_POLL_MS)
        auditHandler.postDelayed(auditRunnable, AUDIT_TICK_MS)
    }

    // --- SUB-3 DIAG temporal: HUD de verificación visual del subtitle delay ---------------------

    private fun renderHud() {
        if (!::hud.isInitialized) return
        val e = engine
        val pos = e?.getPositionMs() ?: 0L
        hud.text = buildString {
            appendLine("BUILD(APK)=$hudBuildId  ENGINE=IptvPlaybackEngine(Media3)  decoderPref=$videoDecoderPreference")
            appendLine("SUB DELAY = ${hudDelayMs} ms   (engine=${e?.getSubtitleDelayMs() ?: 0} ms)   pos=${pos} ms")
            appendLine("track MIME=[$hudTrackMimes]   delayDecoder=$hudDelayDecoderMime")
            appendLine("cue: $hudCue")
            append("VISIBLE CUE: \"$hudLastVisibleCue\"")
        }
    }

    private fun applySubDelay(newMs: Long) {
        hudDelayMs = newMs.coerceIn(-120_000L, 120_000L)
        engine?.setSubtitleDelayMs(hudDelayMs)
        TramaLog.d(AUDIT_TAG, "SUBDELAY_HUD -> ${hudDelayMs}ms")
        renderHud()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { applySubDelay(hudDelayMs - 1_000); return true }
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { applySubDelay(hudDelayMs + 1_000); return true }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { applySubDelay(hudDelayMs - 10_000); return true }
            android.view.KeyEvent.KEYCODE_DPAD_UP -> { applySubDelay(hudDelayMs + 10_000); return true }
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> { applySubDelay(0); return true }
            android.view.KeyEvent.KEYCODE_1 -> { applySubDelay(0); return true }
            android.view.KeyEvent.KEYCODE_2 -> { applySubDelay(10_000); return true }
            android.view.KeyEvent.KEYCODE_3 -> { applySubDelay(-10_000); return true }
            android.view.KeyEvent.KEYCODE_4 -> { applySubDelay(30_000); return true }
            // Prueba de seek (validación del envoltorio de MediaPeriod): +/- 60 s.
            android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, android.view.KeyEvent.KEYCODE_F -> {
                engine?.let { it.seek(it.getPositionMs() + 60_000); TramaLog.d(AUDIT_TAG, "SEEK_TEST -> ${it.getPositionMs() + 60_000}ms") }
                return true
            }
            android.view.KeyEvent.KEYCODE_MEDIA_REWIND, android.view.KeyEvent.KEYCODE_R -> {
                engine?.let { it.seek((it.getPositionMs() - 60_000).coerceAtLeast(0)); TramaLog.d(AUDIT_TAG, "SEEK_TEST -> back 60s") }
                return true
            }
            // Prueba de selección de pistas: A = siguiente audio, V = siguiente vídeo.
            android.view.KeyEvent.KEYCODE_A -> {
                audioCycle = (audioCycle + 1); TramaLog.d(AUDIT_TAG, "AVTRACK_TEST selectAudioTrack($audioCycle)"); engine?.selectAudioTrack(audioCycle); return true
            }
            android.view.KeyEvent.KEYCODE_V -> {
                videoCycle = (videoCycle + 1); TramaLog.d(AUDIT_TAG, "AVTRACK_TEST selectVideoTrack($videoCycle)"); engine?.selectVideoTrack(videoCycle); return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun currentDisplay(): Display? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display
        else @Suppress("DEPRECATION") windowManager.defaultDisplay
    }.getOrNull()

    private fun describeDisplayHdr(): String {
        val d = currentDisplay() ?: return "display=null"
        return runCatching {
            @Suppress("DEPRECATION")
            val types = d.hdrCapabilities?.supportedHdrTypes?.joinToString() ?: "?"
            val ratioAvail =
                if (Build.VERSION.SDK_INT >= 34) "${d.isHdrSdrRatioAvailable} ratio=${d.hdrSdrRatio}"
                else "n/a<34"
            "hdrTypes=[$types] hdrSdrRatioAvailable=$ratioAvail"
        }.getOrDefault("display-hdr=?")
    }

    private fun pollDisplayHdr() {
        val e = engine ?: return
        if (Build.VERSION.SDK_INT < 34) return
        val d = currentDisplay() ?: return
        runCatching {
            val ratio = d.hdrSdrRatio
            // Cuantización gruesa (0.5) + dead-band: el sensor de brillo adaptativo del Pixel hace
            // oscilar hdrSdrRatio constantemente; sólo interesa el salto SDR(≈1.0) -> HDR(>1).
            val bucket = Math.round(ratio * 2f) / 2f
            if (bucket != lastHdrRatioBucket) {
                lastHdrRatioBucket = bucket
                e.markHdr("displayHdrSdrRatio", "ratio=%.2f available=%b".format(ratio, d.isHdrSdrRatioAvailable))
            }
        }
    }

    // El listener de eventos (registerHdrSdrRatioChangedListener) dispara cada ~15 ms por el brillo
    // adaptativo → inutiliza el log. Se usa sólo el sondeo cuantizado de arriba.
    private fun registerHdrRatioListener() = Unit

    private fun unregisterHdrRatioListener() = Unit

    private fun onEngineEvent(event: PlayerEvent) {
        val t = SystemClock.elapsedRealtime() - t0Ms
        when (event) {
            is PlayerEvent.StateChanged -> {
                TramaLog.d(AUDIT_TAG, "t+${t}ms  event=StateChanged -> ${event.state}")
                if (event.state.name == "PLAYING" && firstReadyMs < 0) {
                    firstReadyMs = t
                    TramaLog.d(AUDIT_TAG, "t+${t}ms  >>> PRIMER PLAYING (READY+play) a ${t}ms")
                }
                render("estado: ${event.state}")
            }
            is PlayerEvent.Error -> {
                TramaLog.e(AUDIT_TAG, "t+${t}ms  event=Error: ${event.message}")
                render("ERROR: ${event.message}")
            }
            is PlayerEvent.TracksChanged -> {
                // SUB-3 DIAG temporal
                TramaLog.d(
                    AUDIT_TAG,
                    "t+${t}ms  event=TracksChanged " +
                        "audio=${event.audioTracks.size}${event.audioTracks.joinToString(prefix = " ") { "[id=${it.id} ${it.name} sel=${it.isSelected}]" }} " +
                        "video=${event.videoTracks.size}${event.videoTracks.joinToString(prefix = " ") { "[id=${it.id} ${it.name} ${it.width}x${it.height} sel=${it.isSelected}]" }} " +
                        "subs=${event.subtitleTracks.size}${event.subtitleTracks.joinToString(prefix = " ") { "[id=${it.id} ${it.name} sel=${it.isSelected}]" }}",
                )
                val spec = subSelectSpec
                if (!subSelected && spec != null && event.subtitleTracks.isNotEmpty()) {
                    val target = if (spec == "first") event.subtitleTracks.first().id
                    else spec.toIntOrNull() ?: event.subtitleTracks.first().id
                    subSelected = true
                    TramaLog.d(AUDIT_TAG, "t+${t}ms  SUB-3: selectSubtitleTrack($target)")
                    engine?.selectSubtitleTrack(target)
                    if (hudDelayMs != 0L) engine?.setSubtitleDelayMs(hudDelayMs)
                    renderHud()
                    if (subDelaySeq.isNotEmpty()) {
                        subDelayHandler.postDelayed(subDelayRunnable, subDelayStepMs)
                        TramaLog.d(AUDIT_TAG, "t+${t}ms  SUB-3: subDelaySeq=$subDelaySeq stepMs=$subDelayStepMs arrancada")
                    }
                }
            }
            is PlayerEvent.VideoOutput -> {
                if (firstVoutMs < 0 && event.count > 0) {
                    firstVoutMs = t
                    TramaLog.d(AUDIT_TAG, "t+${t}ms  >>> PRIMER FRAME (vout=${event.count}) a ${t}ms")
                }
                render("vout=${event.count}  pos=${engine?.getPositionMs() ?: 0}ms")
            }
            else -> Unit
        }
    }

    private var zapIndex = 0
    private val zapHandler = Handler(Looper.getMainLooper())

    private fun startAutoZap(
        engine: IptvPlaybackEngine,
        urls: List<String>,
        intervalMs: Long,
        isLive: Boolean,
        isCatchup: Boolean,
    ) {
        TramaLog.d(AUDIT_TAG, "AUTO-ZAP: ${urls.size} canales cada ${intervalMs}ms")
        val runnable = object : Runnable {
            override fun run() {
                val next = urls[zapIndex % urls.size]
                zapIndex++
                val t = SystemClock.elapsedRealtime() - t0Ms
                TramaLog.d(AUDIT_TAG, "t+${t}ms  AUTO-ZAP #$zapIndex -> ${next.substringAfterLast('/')}")
                engine.setMedia(MediaRequest(url = next, isLive = isLive, isCatchup = isCatchup, title = "zap-$zapIndex"), next)
                engine.play()
                zapHandler.postDelayed(this, intervalMs)
            }
        }
        zapHandler.postDelayed(runnable, intervalMs)
    }

    private fun logAuditSnapshot() {
        val e = engine ?: return
        val t = SystemClock.elapsedRealtime() - t0Ms
        TramaLog.d(
            AUDIT_TAG,
            "t+${t}ms  snapshot  state=${e.getState()} playing=${e.isPlaying()} " +
                "pos=${e.getPositionMs()}ms dur=${e.getDurationMs()}ms " +
                "firstReady=${if (firstReadyMs < 0) "-" else "${firstReadyMs}ms"} " +
                "firstFrame=${if (firstVoutMs < 0) "-" else "${firstVoutMs}ms"}"
        )
    }

    private fun render(line: String) {
        status.text = buildString {
            appendLine("IptvPlaybackEngine (Media3) — Fase 3 debug")
            appendLine("superficie: ${renderEngine.storageValue}  videoDecoder: $videoDecoderPreference")
            appendLine("url: $url")
            append(line)
        }
    }

    override fun onDestroy() {
        hdrPollHandler.removeCallbacks(hdrPollRunnable)
        auditHandler.removeCallbacks(auditRunnable)
        zapHandler.removeCallbacksAndMessages(null)
        subDelayHandler.removeCallbacksAndMessages(null) // SUB-3 DIAG temporal
        hudTicker.removeCallbacksAndMessages(null)       // SUB-3 DIAG temporal
        engine?.subTrackDiag = null
        engine?.subDelayDiag = null
        TramaLog.d(
            AUDIT_TAG,
            "END firstReady=${if (firstReadyMs < 0) "NUNCA" else "${firstReadyMs}ms"} " +
                "firstFrame=${if (firstVoutMs < 0) "NUNCA" else "${firstVoutMs}ms"}"
        )
        unregisterHdrRatioListener()
        engine?.release()
        engine = null
        super.onDestroy()
    }

    private companion object {
        const val EXTRA_URL = "url"
        /** V-4/V-5: `auto` (def.) | `hw` | `sw` | `ffmpeg`. */
        const val EXTRA_VIDEO_DECODER = "videoDecoder"
        /** V-5.1: `true` simula "sin SW MediaCodec" para probar `HW → FFmpeg` end-to-end. */
        const val EXTRA_SIM_NO_SW_CODEC = "simNoSwCodec"
        /** `true` fuerza el SW MediaCodec de referencia (`c2.android.*`), ignorando FFmpeg. */
        const val EXTRA_SIM_NO_FFMPEG = "simNoFfmpeg"
        /** Auditoría catch-up: `live` (def.) | `catchup` | `vod` — fija isLive/isCatchup. */
        const val EXTRA_MODE = "mode"
        /** Auditoría catch-up: `true` → sonda HTTP independiente antes de Media3. */
        const val EXTRA_HTTP_PROBE = "httpProbe"
        /** Auditoría zapping: `-e zapUrls "u1,u2,u3"` + `-e zapIntervalMs 2000`. */
        const val EXTRA_ZAP_URLS = "zapUrls"
        const val EXTRA_ZAP_INTERVAL_MS = "zapIntervalMs"
        const val AUDIT_TAG = "IptvAudit"
        const val AUDIT_TICK_MS = 1_000L
        const val AUDIT_MAX_TICKS = 60
        const val DEFAULT_HLS =
            "https://devstreaming-cdn.apple.com/videos/streaming/examples/" +
                "img_bipbop_adv_example_ts/master.m3u8"
        const val HDR_POLL_MS = 300L
        const val HDR_POLL_MAX = 400
    }
}
