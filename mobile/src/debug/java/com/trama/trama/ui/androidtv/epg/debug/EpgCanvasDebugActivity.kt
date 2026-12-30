package com.trama.trama.ui.androidtv.epg.debug

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.widget.FrameLayout
import android.widget.TextView
import com.trama.trama.TramaApplication
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.ui.androidtv.epg.data.EpgGuideSession
import com.trama.trama.ui.androidtv.epg.data.EpgGuideSnapshot
import com.trama.trama.ui.androidtv.epg.data.real.EpgWindowProgramSourceAdapter
import com.trama.trama.ui.androidtv.epg.data.real.TvEpgRefSourceAdapter
import com.trama.trama.ui.androidtv.epg.data.real.TvGuideChannelSourceAdapter
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgGuideData
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import com.trama.trama.ui.androidtv.epg.navigation.EpgDirection
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigationController
import com.trama.trama.ui.androidtv.epg.render.EpgCanvasView
import com.trama.trama.ui.androidtv.epg.render.EpgGuideConfigFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * PROVISIONAL (solo builds debug): harness del renderer canvas + navegación D-pad con datos
 * FICTICIOS (por defecto) o REALES (`--ez real true`, Fase 3: sesión sobre la capa de datos EPG).
 * NO es la pantalla TV definitiva.
 *
 *   ↑ ↓ fila (instante intacto) · ← → instante (fila intacta) · OK activa el programa del instante
 *   (solo log) · BACK salir · 0 "ir al directo" · 1/2 experimento sin/con texto ·
 *   3 (solo real) fuerza una ingesta EPG completa = swap atómico + versión nueva mientras se navega.
 *
 * Lanzar: adb shell am start -n com.trama.trama/.ui.androidtv.epg.debug.EpgCanvasDebugActivity [--ez real true]
 * Log (tag Trama:EpgMetrics): EPG1 = renderer/teclas · EPG3 = sesión y capa de datos.
 */
class EpgCanvasDebugActivity : Activity() {

    private lateinit var epg: EpgCanvasView
    private lateinit var overlay: TextView
    private var controller: EpgNavigationController? = null
    private var session: EpgGuideSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var snapshotJob: Job? = null
    private val handler = Handler(Looper.getMainLooper())
    private var maxDrawNanos = 0L
    private var lastFrames = 0L
    private val zone: ZoneId = ZoneId.systemDefault()
    private val timeFormat = DateTimeFormatter.ofPattern("EEE HH:mm")
    private var realMode = false

    private val statsTick = object : Runnable {
        override fun run() {
            val s = epg.stats
            val frames = s.frames - lastFrames
            lastFrames = s.frames
            EpgMetrics.log(
                "EPG1", null,
                "phase" to "stats", "mode" to (if (realMode) "real" else "fake"), "frames" to frames, "lastDrawMs" to s.drawNanos / 1_000_000.0,
                "maxDrawMs" to maxDrawNanos / 1_000_000.0, "rows" to s.rowsDrawn, "programs" to s.programsDrawn,
                "labels" to s.labelsDrawn, "firstRow" to s.firstRow, "lastRow" to s.lastRow,
                "rowsMs" to s.rowsNanos / 1_000_000.0, "channelMs" to s.channelNanos / 1_000_000.0, "timeBarMs" to s.timeBarNanos / 1_000_000.0,
                "scrollX" to epg.viewport.scrollXPx, "scrollY" to epg.viewport.scrollYPx, "dataRows" to epg.data.rowCount,
                "selRow" to controller?.selection?.rowIndex, "selInstant" to controller?.selection?.let { fmt(it.instantMs) },
                "selProgram" to controller?.selectedProgram?.title
            )
            maxDrawNanos = 0L
            updateOverlay()
            handler.postDelayed(this, 2_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        realMode = intent.getBooleanExtra("real", false)
        val root = FrameLayout(this)
        epg = EpgCanvasView(this)
        epg.configure(EpgGuideConfigFactory.fromResources(resources), zone)
        val now = System.currentTimeMillis()
        root.addView(epg, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        overlay = TextView(this).apply {
            setTextColor(Color.YELLOW)
            setBackgroundColor(0x99000000.toInt())
            textSize = 11f
            setPadding(12, 6, 12, 6)
        }
        root.addView(overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))
        setContentView(root)
        epg.viewTreeObserver.addOnDrawListener { if (epg.stats.drawNanos > maxDrawNanos) maxDrawNanos = epg.stats.drawNanos }

        if (realMode) startRealSession(now) else epg.setData(EpgSampleData.generate(originMs = now), scrollToTimeMs = now - 30 * 60_000L)

        // El controlador se crea cuando el View conoce su tamaño real (viewport en px) y hay datos.
        epg.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, orr, ob ->
            val w = r - l
            val h = b - t
            if (w <= 0 || h <= 0) return@addOnLayoutChangeListener
            val areaW = (w - epg.config.channelColumnWidthPx).coerceAtLeast(1)
            val areaH = (h - epg.config.timeBarHeightPx).coerceAtLeast(1)
            val c = controller
            if (c == null) {
                if (epg.data === EpgGuideData.Empty) return@addOnLayoutChangeListener
                createController(epg.data, EpgViewport(scrollXPx = epg.viewport.scrollXPx, scrollYPx = 0, widthPx = areaW, heightPx = areaH), now)
            } else if ((orr - ol) != w || (ob - ot) != h) {
                c.onViewportSizeChanged(areaW, areaH)
            }
        }
    }

    private fun createController(data: EpgGuideData, viewport: EpgViewport, instantMs: Long) {
        val geometry = EpgGeometry(data.timelineOriginMs, epg.config.timeScale, epg.config.rowHeightPx)
        val created = EpgNavigationController(epg.config, geometry, data, viewport, instantMs, 0)
        created.onStateChanged = { state -> epg.applyState(state) }
        created.onSelectionChanged = { sel -> session?.onSelectionChanged(sel.rowIndex, sel.instantMs) }
        created.onProgramActivated = { row, program ->
            EpgMetrics.log("EPG1", null, "phase" to "activate", "row" to row, "program" to program.title, "start" to fmt(program.startMs), "end" to fmt(program.endMs))
        }
        controller = created
        epg.applyState(created.state)
        session?.onSelectionChanged(created.selection.rowIndex, created.selection.instantMs)
    }

    /** Fase 3: sesión real sobre AppContainer (todas las cadenas de la lista activa). */
    private fun startRealSession(now: Long) {
        val container = (application as TramaApplication).container
        val created = EpgGuideSession(
            config = epg.config,
            channels = TvGuideChannelSourceAdapter(container.tvGuideRepository),
            refs = TvEpgRefSourceAdapter(container.tvEpgService),
            programs = EpgWindowProgramSourceAdapter(container.epgWindowEngine),
            scope = scope,
            dispatcher = Dispatchers.Main.immediate,
            log = { event, fields -> EpgMetrics.log("EPG3", null, *(listOf("phase" to event) + fields.toList()).toTypedArray()) }
        )
        session = created
        created.start(TvGuideConstants.ALL_CHANNELS_ID, now)
        snapshotJob = scope.launch {
            created.snapshots.collect { snapshot -> applySnapshot(snapshot, now) }
        }
    }

    private fun applySnapshot(snapshot: EpgGuideSnapshot, now: Long) {
        val c = controller
        val firstData = epg.data === EpgGuideData.Empty
        epg.setData(snapshot, scrollToTimeMs = if (firstData) now - 30 * 60_000L else null)
        if (c != null) {
            c.updateData(snapshot)
            epg.applyState(c.state)
        } else if (epg.width > 0 && snapshot.rowCount > 0) {
            val areaW = (epg.width - epg.config.channelColumnWidthPx).coerceAtLeast(1)
            val areaH = (epg.height - epg.config.timeBarHeightPx).coerceAtLeast(1)
            createController(snapshot, EpgViewport(epg.viewport.scrollXPx, 0, areaW, areaH), now)
        }
        val rows = epg.visibleRows()
        if (!rows.isEmpty()) session?.onVisibleRows(rows.first, rows.last)
        EpgMetrics.log("EPG3", null, "phase" to "snapshot", "session" to snapshot.sessionId, "rows" to snapshot.rowCount, "version" to snapshot.dataVersion,
            "coverage" to "${fmt(snapshot.coverage.startMs)}..${fmt(snapshot.coverage.endMs)}", "loadedRows" to (0 until snapshot.rowCount).count { snapshot.programsAt(it).isNotEmpty() })
    }

    override fun onResume() {
        super.onResume()
        handler.post(statsTick)
    }

    override fun onPause() {
        handler.removeCallbacks(statsTick)
        super.onPause()
    }

    override fun onDestroy() {
        session?.close()
        scope.cancel()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val c = controller ?: return super.onKeyDown(keyCode, event)
        val handled = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { c.move(EpgDirection.LEFT); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { c.move(EpgDirection.RIGHT); true }
            KeyEvent.KEYCODE_DPAD_UP -> { c.move(EpgDirection.UP); true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { c.move(EpgDirection.DOWN); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { c.activate(); true }
            KeyEvent.KEYCODE_0 -> { c.jumpToInstant(System.currentTimeMillis()); true }
            // Experimento de medición: 1 = sin texto en las celdas, 2 = con texto (para aislar el coste de drawText).
            KeyEvent.KEYCODE_1 -> { epg.configure(EpgGuideConfigFactory.fromResources(resources).copy(minTextCellWidthPx = Int.MAX_VALUE), zone); epg.applyState(c.state); true }
            KeyEvent.KEYCODE_2 -> { epg.configure(EpgGuideConfigFactory.fromResources(resources), zone); epg.applyState(c.state); true }
            KeyEvent.KEYCODE_3 -> { if (realMode) forceEpgRefresh(); true }
            else -> false
        }
        if (handled) {
            val s = c.selection
            EpgMetrics.log(
                "EPG1", null, "phase" to "key", "key" to KeyEvent.keyCodeToString(keyCode),
                "row" to s.rowIndex, "channel" to epg.data.let { if (s.rowIndex in 0 until it.rowCount) it.channelAt(s.rowIndex).name else null },
                "instant" to fmt(s.instantMs), "program" to c.selectedProgram?.title,
                "scrollX" to c.viewport.scrollXPx, "scrollY" to c.viewport.scrollYPx
            )
            val rows = epg.visibleRows()
            if (!rows.isEmpty()) session?.onVisibleRows(rows.first, rows.last)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Ingesta EPG completa forzada (descarga + staging + swap atómico + versión nueva) con la guía abierta. */
    private fun forceEpgRefresh() {
        val container = (application as TramaApplication).container
        scope.launch(Dispatchers.IO) {
            val playlist = container.playlistRepository.getPlaylists().first().firstOrNull()
            if (playlist == null) {
                EpgMetrics.log("EPG3", null, "phase" to "refreshSkipped", "reason" to "sin listas")
                return@launch
            }
            EpgMetrics.log("EPG3", null, "phase" to "refreshStart", "playlist" to playlist.id)
            val result = container.tvEpgService.refreshAllSources(playlist.id, playlist.userAgent)
            EpgMetrics.log("EPG3", null, "phase" to "refreshDone", "result" to result.toString())
        }
    }

    private fun fmt(ms: Long): String = timeFormat.format(Instant.ofEpochMilli(ms).atZone(zone))

    private fun updateOverlay() {
        val range = epg.visibleTimeRange()
        val rows = epg.visibleRows()
        val s = controller?.selection
        overlay.text = "PROVISIONAL ${if (realMode) "REAL" else "FAKE"} · scrollX=${epg.viewport.scrollXPx} scrollY=${epg.viewport.scrollYPx} filas=${epg.data.rowCount}\n" +
            "izq=${fmt(range.startMs)} visibles=${if (rows.isEmpty()) "-" else "${rows.first}..${rows.last}"}\n" +
            "sel fila=${s?.rowIndex} instante=${s?.let { fmt(it.instantMs) }} prog=${controller?.selectedProgram?.title ?: "(hueco)"}\n" +
            "draw=${"%.2f".format(epg.stats.drawNanos / 1_000_000.0)} ms rows=${epg.stats.rowsDrawn} progs=${epg.stats.programsDrawn}"
    }
}
