package com.trama.trama.core.net.splitvpn

import android.content.Context
import android.content.SharedPreferences
import com.trama.trama.BuildConfig
import com.trama.trama.core.util.TramaLog
import com.trama.trama.recording.RecordingSmbConfig
import java.io.File
import java.util.LinkedHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Registro de destinos de red para el split VPN del router.
 *
 * **Solo observa.** Se llama desde los puntos donde ya hay información de red ([com.trama.trama.core.net.NetTrace]
 * y los cargadores `HttpURLConnection`); no abre conexiones, no cambia redirecciones ni reintenta
 * peticiones del reproductor.
 *
 *  - **Nunca bloquea al llamante**: [record] solo consulta un booleano, una tabla de deduplicación
 *    en memoria y encola; la escritura en disco y la subida SMB ocurren en un único hilo propio de
 *    prioridad baja.
 *  - **Desactivado por defecto** ([SplitVpnPrefs.enabled]). Desactivado, el coste es un `if`.
 *  - **Solo hosts e IP**: ninguna ruta, query, cabecera ni credencial llega a este paquete.
 *  - **Sin red SMB = sin problema**: los eventos se acumulan en [DestinationSpool] (límite 512 KB) y
 *    se suben con reintento exponencial (30 s → 15 min) cuando el recurso vuelva.
 */
object DestinationRecorder {

    private const val TAG = "SplitVpn"
    private const val DEDUP_TTL_MS = 6L * 60 * 60 * 1000
    private const val DEDUP_MAX_ENTRIES = 2_000
    private const val MAX_QUEUED = 500
    private const val FLUSH_DELAY_MS = 20_000L
    private const val BACKOFF_MIN_MS = 30_000L
    private const val BACKOFF_MAX_MS = 15L * 60 * 1000

    /** Componentes cuya petición no es un destino de Trama (calentamiento del TLS hacia Google). */
    private val IGNORED_COMPONENTS = setOf("warmup-tls")

    @Volatile var enabled: Boolean = false
        private set

    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null
    private var spool: DestinationSpool? = null
    private var sink: DestinationSink? = null
    private var device: String = "device"
    private var appVersion: String = BuildConfig.VERSION_NAME

    private val queued = AtomicInteger(0)
    private val dedupLock = Any()
    private val dedup = object : LinkedHashMap<String, Long>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) =
            size > DEDUP_MAX_ENTRIES
    }
    private var flushScheduled = false
    private var backoffMs = BACKOFF_MIN_MS
    private var currentBatchName: String? = null

    private val executor by lazy {
        ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "splitvpn-recorder").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }.apply { setRemoveOnCancelPolicy(true) }
    }

    /**
     * Llamar una vez desde `Application.onCreate`. No hace E/S en el hilo llamante: la lectura de
     * preferencias y la creación de la carpeta de la cola ocurren en el hilo trabajador.
     */
    fun install(context: Context, smbConfigProvider: () -> RecordingSmbConfig?) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        executor.execute {
            runCatching {
                val p = app.getSharedPreferences(SplitVpnPrefs.FILE, Context.MODE_PRIVATE)
                prefs = p
                device = SplitVpnPrefs.deviceName(p)
                spool = DestinationSpool(File(app.filesDir, "splitvpn"))
                sink = SmbDestinationSink(smbConfigProvider, SplitVpnPrefs.folder(p))
                enabled = SplitVpnPrefs.isEnabled(p)
                if (enabled && spool?.hasWork() == true) scheduleFlush(FLUSH_DELAY_MS)
            }.onFailure { TramaLog.w(TAG, "init falló: ${it.message}") }
        }
    }

    /** Para pruebas JVM: inyecta cola y destino sin Android. */
    internal fun installForTest(spool: DestinationSpool, sink: DestinationSink, device: String = "test") {
        this.spool = spool
        this.sink = sink
        this.device = device
        this.appVersion = "test"
        this.enabled = true
        appContext = null
    }

    /** Interruptor desde Opciones. Al activar, intenta subir lo pendiente. */
    fun setEnabled(value: Boolean) {
        val app = appContext ?: return
        app.getSharedPreferences(SplitVpnPrefs.FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(SplitVpnPrefs.KEY_ENABLED, value).apply()
        enabled = value
        if (value) executor.execute { if (spool?.hasWork() == true) scheduleFlush(1_000L) }
    }

    // ------------------------------------------------------------------ API de eventos

    /**
     * Un salto HTTP real (red de OkHttp). [chain] son los hosts de los saltos anteriores de la
     * MISMA llamada (puede estar vacía); el salto actual se añade aquí.
     */
    fun onHttpHop(
        component: String,
        host: String,
        ip: String?,
        status: Int?,
        locationHost: String?,
        previousHops: List<String>
    ) {
        if (!enabled || component in IGNORED_COMPONENTS) return
        val h = DestinationFilter.sanitizeHost(host) ?: return
        val literal = DestinationFilter.isIpv4Literal(h)
        val connIp = DestinationFilter.sanitizeIp(ip)
        val next = locationHost?.let { DestinationFilter.sanitizeHost(it) }
        val isRedirect = status != null && status in 300..399
        val chain = previousHops + h
        submit(
            DestinationEvent(
                kind = "http_hop",
                sourceComponent = component,
                resourceType = resourceTypeOf(component),
                requestedHost = h,
                destinationIp = connIp ?: if (literal) h else null,
                ipSource = if (connIp != null) "connection" else if (literal) "literal" else null,
                httpStatus = status,
                redirectToHost = if (isRedirect) next else null,
                redirectChain = chain,
                hop = previousHops.size,
                finalHost = if (status != null && !isRedirect) h else null
            )
        )
    }

    /** Resolución DNS observada. Las IP son *candidatas*: no dicen a cuál se conectará el socket. */
    fun onDns(component: String, host: String, addresses: List<String>) {
        if (!enabled || component in IGNORED_COMPONENTS) return
        val h = DestinationFilter.sanitizeHost(host) ?: return
        if (DestinationFilter.isIpv4Literal(h)) return
        val ips = addresses.mapNotNull { DestinationFilter.sanitizeIp(it) }.distinct()
        if (ips.isEmpty()) return
        submit(
            DestinationEvent(
                kind = "dns", sourceComponent = component, resourceType = resourceTypeOf(component),
                requestedHost = h, resolvedIps = ips
            )
        )
    }

    /** Solo se conoce la URL pedida (LibVLC, Glide, `HttpURLConnection`): sin IP ni redirecciones. */
    fun onRequest(component: String, url: String) {
        if (!enabled || component in IGNORED_COMPONENTS) return
        val h = DestinationFilter.hostOfUrl(url) ?: return
        val literal = DestinationFilter.isIpv4Literal(h)
        submit(
            DestinationEvent(
                kind = "request", sourceComponent = component, resourceType = resourceTypeOf(component),
                requestedHost = h,
                destinationIp = if (literal) h else null,
                ipSource = if (literal) "literal" else null,
                redirectChain = listOf(h), hop = 0
            )
        )
    }

    /**
     * Resultado de una petición `HttpURLConnection` (que sigue redirecciones por dentro): se conocen
     * el host pedido y el host FINAL, **no** los intermedios ni la IP.
     */
    fun onUrlConnectionResult(component: String, requestedUrl: String, finalUrl: String?, status: Int?) {
        if (!enabled || component in IGNORED_COMPONENTS) return
        val req = DestinationFilter.hostOfUrl(requestedUrl) ?: return
        val fin = finalUrl?.let { DestinationFilter.hostOfUrl(it) }
        val chain = if (fin != null && fin != req) listOf(req, fin) else listOf(req)
        val literalFinal = fin?.takeIf { DestinationFilter.isIpv4Literal(it) }
        submit(
            DestinationEvent(
                kind = "request", sourceComponent = component, resourceType = resourceTypeOf(component),
                requestedHost = req,
                destinationIp = literalFinal ?: req.takeIf { DestinationFilter.isIpv4Literal(it) },
                ipSource = if (literalFinal != null || DestinationFilter.isIpv4Literal(req)) "literal" else null,
                httpStatus = status, redirectChain = chain, hop = 0,
                finalHost = fin
            )
        )
        if (fin != null && fin != req) {
            // El destino final también es un destino por derecho propio (p. ej. el CDN).
            submit(
                DestinationEvent(
                    kind = "request", sourceComponent = component, resourceType = resourceTypeOf(component),
                    requestedHost = fin,
                    destinationIp = literalFinal, ipSource = if (literalFinal != null) "literal" else null,
                    redirectChain = chain, hop = 1, finalHost = fin
                )
            )
        }
    }

    // ------------------------------------------------------------------ interno

    private fun submit(event: DestinationEvent) {
        val now = System.currentTimeMillis()
        val key = event.dedupKey()
        synchronized(dedupLock) {
            val last = dedup[key]
            if (last != null && now - last < DEDUP_TTL_MS) return
            dedup[key] = now
        }
        if (queued.incrementAndGet() > MAX_QUEUED) {
            queued.decrementAndGet()
            return // el hilo trabajador no da abasto: se descarta antes que acumular memoria
        }
        executor.execute {
            try {
                val s = spool ?: return@execute
                val id = UUID.randomUUID().toString().take(12)
                val line = event.toJsonLine(id, now, device, appVersion)
                val dropped = s.append(line)
                if (dropped > 0) TramaLog.w(TAG, "cola llena: descartadas $dropped líneas antiguas")
                scheduleFlush(FLUSH_DELAY_MS)
            } catch (t: Throwable) {
                TramaLog.w(TAG, "no se pudo encolar: ${t.message}")
            } finally {
                queued.decrementAndGet()
            }
        }
    }

    /** Solo se llama desde el hilo trabajador. */
    private fun scheduleFlush(delayMs: Long) {
        if (flushScheduled) return
        flushScheduled = true
        executor.schedule({ flush() }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun flush() {
        flushScheduled = false
        val s = spool ?: return
        val k = sink ?: return
        if (!enabled) return
        try {
            val lines = s.beginBatch() ?: return
            val name = currentBatchName ?: newBatchName().also { currentBatchName = it }
            val bytes = (lines.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8)
            val result = k.deliver(name, bytes)
            if (result.isSuccess) {
                s.commitBatch()
                currentBatchName = null
                backoffMs = BACKOFF_MIN_MS
                TramaLog.d(TAG, "subido lote $name (${lines.size} eventos)")
                if (s.hasWork()) scheduleFlush(FLUSH_DELAY_MS)
            } else {
                TramaLog.w(TAG, "subida falló (${result.exceptionOrNull()?.javaClass?.simpleName}); " +
                    "reintento en ${backoffMs / 1000}s")
                scheduleFlush(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(BACKOFF_MAX_MS)
            }
        } catch (t: Throwable) {
            TramaLog.w(TAG, "flush falló: ${t.message}")
            scheduleFlush(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(BACKOFF_MAX_MS)
        }
    }

    /** Fuerza una subida inmediata (pruebas). */
    internal fun flushNowForTest() = flush()

    private fun newBatchName(): String {
        val ts = java.text.SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date())
        return "$device-$ts-${UUID.randomUUID().toString().take(6)}"
    }

    private fun resourceTypeOf(component: String): String = when (component) {
        "stream-directo" -> "live_stream"
        "stream-vod" -> "vod_stream"
        "xtream" -> "panel_api"
        "playlist" -> "playlist"
        "epg" -> "epg"
        "hls-resolver" -> "hls_manifest"
        "recorder-ts", "recorder-hls", "recorder-probe" -> "recording"
        "tmdb" -> "metadata_api"
        "deportes" -> "sports_api"
        "imagen" -> "image"
        "libvlc" -> "live_stream"
        else -> if (component.startsWith("dns")) "dns" else "other"
    }

}
