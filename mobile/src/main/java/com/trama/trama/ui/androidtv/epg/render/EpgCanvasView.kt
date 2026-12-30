package com.trama.trama.ui.androidtv.epg.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.trama.trama.R
import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgGuideData
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigationState
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigator
import com.trama.trama.ui.androidtv.epg.navigation.EpgSelection
import java.time.ZoneId

/**
 * Guía EPG canvas, Fase 1: UN solo View que pinta columna de canales, barra de horas, divisiones,
 * programas (con texto), huecos e indicador de "ahora". Sin hijos, sin RecyclerView, sin
 * `requestLayout` por datos: los datos y el scroll solo provocan `invalidate()`.
 *
 * Toda la conversión tiempo ↔ píxel sale de [EpgGeometry] (Fase 0); aquí no hay una segunda
 * geometría. El plano es absoluto: `x = geometry.xFromTime(t) - viewport.scrollXPx`.
 *
 * Scroll: dos enteros independientes en [viewport]. [scrollVerticallyBy] no toca `scrollXPx` ni el
 * origen temporal; [scrollHorizontallyBy] no toca `scrollYPx`. Cambiar de fila NUNCA mueve el
 * tiempo: esa es la base sobre la que la Fase 2 construirá ↑/↓.
 *
 * `onDraw` no asigna objetos (salvo cadenas nuevas de la caché de texto en el primer uso), no mide
 * el mismo texto dos veces, y solo recorre filas y programas que solapan el viewport (búsqueda
 * binaria de la geometría). Nada de I/O ni de imágenes aquí.
 */
class EpgCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Estadísticas del último frame (para tests y para el harness); campos mutables, sin asignar. */
    class DrawStats {
        var rowsDrawn = 0
        var programsDrawn = 0
        var labelsDrawn = 0
        /** Fase 2: qué se pintó como selección en el último frame. */
        var selectedProgramId = -1L
        var selectedGapDrawn = false
        var firstRow = -1
        var lastRow = -1
        var drawNanos = 0L
        var frames = 0L
        /** Desglose del último frame (ns): área de programas, columna de canal, barra de horas. */
        var rowsNanos = 0L
        var channelNanos = 0L
        var timeBarNanos = 0L
        internal fun reset() { rowsDrawn = 0; programsDrawn = 0; labelsDrawn = 0; selectedProgramId = -1L; selectedGapDrawn = false; firstRow = -1; lastRow = -1; rowsNanos = 0L; channelNanos = 0L; timeBarNanos = 0L }
    }

    var config: EpgGuideConfig = EpgGuideConfig()
        private set
    var geometry: EpgGeometry = EpgGeometry(0L, config.timeScale, config.rowHeightPx)
        private set
    var data: EpgGuideData = EpgGuideData.Empty
        private set
    var viewport: EpgViewport = EpgViewport(0, 0, 1, 1)
        private set
    /** Fase 2: selección lógica `(fila, instante)` que se PINTA. La posee el controlador, no el View. */
    var selection: EpgSelection? = null
        private set
    var clock: () -> Long = { System.currentTimeMillis() }
    /** Fase 4: logos ya decodificados (caché fuera del Canvas). `onDraw` solo consulta; nunca carga. */
    var logoProvider: ((String) -> Bitmap?)? = null
    /** ¿Tiene catch-up este canal? Mismo patrón que [logoProvider]: resuelto fuera (I/O), `onDraw` solo consulta. */
    var catchupProvider: ((channelId: String) -> Boolean)? = null
    /** ¿Está bloqueado por control parental este canal? Mismo patrón que [catchupProvider], pero
     *  resuelto en memoria (sin I/O) por el fragment. */
    var parentalLockProvider: ((channelId: String) -> Boolean)? = null
    var zone: ZoneId = ZoneId.systemDefault()
        private set

    val stats = DrawStats()

    private var textCache = EpgTextCache(config.textCacheSize, zone)
    private var navigator = EpgNavigator(config, geometry, data)

    // ---- pinturas preparadas una sola vez ----
    private val backgroundPaint = Paint()
    private val channelColumnPaint = Paint()
    private val timeBarPaint = Paint()
    private val dividerPaint = Paint()
    private val programPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val programPastPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val programCurrentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val programCurrentBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val gapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nowPaint = Paint()
    private val nowLinePaint = Paint()
    private val nowDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var selectionTopColor = 0
    private var selectionBottomColor = 0
    private val selectionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val selectionGapBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val programTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val programPastTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    /** Título de la celda SELECCIONADA (cursor encima): el gris normal apenas contrasta sobre el
     *  verde de selección (luminancia casi igual), así que usa su propio blanco. */
    private val programSelectedTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    /** Hueco "Sin información": mismo texto tanto si es toda la fila (canal sin datos) como si es
     *  un hueco suelto dentro de una fila con programas reales. */
    private val gapNoInfoTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val timeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val channelTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val timeRangeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    /** Horario/duración de la celda seleccionada: mismo criterio que [programSelectedTextPaint]. */
    private val timeRangeSelectedTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val nowBadgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val programStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val channelTilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val timeTickPaint = Paint()

    private val rect = RectF()
    private val logoRect = RectF()
    private val logoPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val weekdayTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var gapTitle: String = ""
    /** Insignia de catch-up (misma referencia visual que móvil: ic_history, blanco): cargada UNA
     *  vez, nunca decodificada en onDraw. Un `VectorDrawable` pequeño se pinta directamente, sin
     *  pasar por Bitmap. */
    private val catchupIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_history)
        ?.mutate()
        ?.apply { setTint(ContextCompat.getColor(context, R.color.epg_channel_text)) }
    /** Insignia de canal con control parental (mismo hueco/tamaño/estilo que [catchupIcon], solo
     *  cambia el icono): si un canal tiene AMBAS a la vez, el candado manda -- ver [drawChannel]. */
    private val parentalLockIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_lock_outline)
        ?.mutate()
        ?.apply { setTint(ContextCompat.getColor(context, R.color.epg_channel_text)) }
    private val catchupBadgeRect = Rect()
    // Desplazamientos de línea base por pintura, calculados una vez por configuración (no por texto).
    private var programTextBaselineOffset = 0f
    private var timeTextBaselineOffset = 0f
    private var weekdayTextBaselineOffset = 0f
    private var channelTextBaselineOffset = 0f
    private var nowBadgeTextBaselineOffset = 0f
    private var programLineHeight = 0f
    private var timeRangeLineHeight = 0f
    // Selección resuelta una vez por frame (no por programa).
    private var frameSelectedRow = -1
    private var frameSelectedProgramId = -1L
    private var frameGapStartMs = 0L
    private var frameGapEndMs = 0L

    private val nowTick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, config.nowTickMs)
        }
    }

    init {
        applyColors()
        applyTypefaces()
        applyConfig(config)
        setWillNotDraw(false)
        gapTitle = context.getString(R.string.epg_no_information)
    }

    // ------------------------------------------------------------------ configuración

    fun configure(config: EpgGuideConfig, zone: ZoneId = this.zone) {
        this.zone = zone
        applyConfig(config)
        textCache = EpgTextCache(config.textCacheSize, zone)
        geometry = EpgGeometry(geometry.originMs, config.timeScale, config.rowHeightPx)
        navigator = EpgNavigator(config, geometry, data)
        clampAndInvalidate()
    }

    /**
     * Datos nuevos. El origen temporal es el inicio de la cobertura: solo cambia al cambiar de datos
     * (sesión), nunca por scroll. [scrollToTimeMs] fija el borde izquierdo inicial.
     */
    fun setData(data: EpgGuideData, scrollToTimeMs: Long? = null) {
        val sameOrigin = data.timelineOriginMs == geometry.originMs && this.data !== EpgGuideData.Empty
        this.data = data
        if (!sameOrigin) {
            // Sesión nueva: origen nuevo. La selección la volverá a aplicar el controlador.
            geometry = EpgGeometry(data.timelineOriginMs, config.timeScale, config.rowHeightPx)
            selection = null
        }
        // Mismo origen (actualización de datos dentro de la sesión): viewport y selección intactos;
        // solo se repinta con lo nuevo. Ni scrollX, ni instante, ni fila cambian aquí.
        navigator = EpgNavigator(config, geometry, data)
        if (scrollToTimeMs != null) {
            viewport = geometry.viewportStartingAt(scrollToTimeMs, viewport)
        }
        clampAndInvalidate()
    }

    private fun applyConfig(config: EpgGuideConfig) {
        this.config = config
        programTextPaint.textSize = config.programTextSizePx
        programPastTextPaint.textSize = config.programTextSizePx
        programSelectedTextPaint.textSize = config.programTextSizePx
        gapNoInfoTextPaint.textSize = config.programTextSizePx
        timeRangeTextPaint.textSize = config.programTimeRangeTextSizePx
        timeRangeSelectedTextPaint.textSize = config.programTimeRangeTextSizePx
        timeTextPaint.textSize = config.timeTextSizePx
        timeTextPaint.textAlign = if (config.timeLabelsLeftAligned) Paint.Align.LEFT else Paint.Align.CENTER
        nowBadgeTextPaint.textSize = config.programTimeRangeTextSizePx
        // Más pequeña que la hora: "mié. 10 sept." es más largo que "16:00" y debe caber en la
        // columna de canal (ver drawWeekdayLabel/dateLabel en onDraw).
        weekdayTextPaint.textSize = config.timeTextSizePx * 0.75f
        channelTextPaint.textSize = config.channelTextSizePx
        nowPaint.strokeWidth = config.nowIndicatorWidthPx.toFloat()
        nowLinePaint.strokeWidth = config.nowIndicatorWidthPx.toFloat()
        selectionBorderPaint.strokeWidth = config.selectionBorderWidthPx
        selectionGapBorderPaint.strokeWidth = config.selectionBorderWidthPx
        programCurrentBorderPaint.strokeWidth = 1.5f
        programStrokePaint.strokeWidth = config.programStrokeWidthPx.coerceAtLeast(0.5f)
        programTextBaselineOffset = -(programTextPaint.descent() + programTextPaint.ascent()) / 2f
        timeTextBaselineOffset = -(timeTextPaint.descent() + timeTextPaint.ascent()) / 2f
        weekdayTextBaselineOffset = -(weekdayTextPaint.descent() + weekdayTextPaint.ascent()) / 2f
        channelTextBaselineOffset = -(channelTextPaint.descent() + channelTextPaint.ascent()) / 2f
        nowBadgeTextBaselineOffset = -(nowBadgeTextPaint.descent() + nowBadgeTextPaint.ascent()) / 2f
        programLineHeight = programTextPaint.descent() - programTextPaint.ascent()
        timeRangeLineHeight = timeRangeTextPaint.descent() - timeRangeTextPaint.ascent()
    }

    /** Tipografía de la guía: Fira Sans, la misma que el resto de la app (y del apartado TV). */
    private fun applyTypefaces() {
        val regular = runCatching { ResourcesCompat.getFont(context, R.font.fira_sans_regular) }.getOrNull() ?: return
        val bold = runCatching { ResourcesCompat.getFont(context, R.font.fira_sans_bold) }.getOrNull() ?: regular
        // Título del programa en negrita (referencia visual del usuario); el horario/duración
        // (timeRangeTextPaint) se queda en regular para marcar la jerarquía entre las dos líneas.
        programTextPaint.typeface = bold
        programPastTextPaint.typeface = bold
        programSelectedTextPaint.typeface = bold
        gapNoInfoTextPaint.typeface = regular
        timeRangeTextPaint.typeface = regular
        timeRangeSelectedTextPaint.typeface = regular
        channelTextPaint.typeface = regular
        weekdayTextPaint.typeface = regular
        nowBadgeTextPaint.typeface = regular
        timeTextPaint.typeface = bold
    }

    private fun applyColors() {
        fun color(id: Int) = ContextCompat.getColor(context, id)
        backgroundPaint.color = color(R.color.epg_background)
        channelColumnPaint.color = color(R.color.epg_channel_column_background)
        timeBarPaint.color = color(R.color.epg_time_bar_background)
        dividerPaint.color = color(R.color.epg_time_divider)
        programPaint.color = color(R.color.epg_program_background)
        programPastPaint.color = color(R.color.epg_program_past_background)
        programCurrentPaint.color = color(R.color.epg_program_current_fill)
        programCurrentBorderPaint.color = color(R.color.epg_program_current_border)
        gapPaint.color = color(R.color.epg_gap_background)
        nowPaint.color = color(R.color.epg_now_indicator)
        nowLinePaint.color = color(R.color.epg_now_line)
        nowDotPaint.color = color(R.color.epg_now_line)
        selectionPaint.color = color(R.color.epg_selection_solid)
        selectionTopColor = color(R.color.epg_selection_top)
        selectionBottomColor = color(R.color.epg_selection_bottom)
        selectionBorderPaint.color = color(R.color.epg_selection_border)
        selectionGapBorderPaint.color = color(R.color.epg_selection_gap_border)
        programTextPaint.color = color(R.color.epg_program_text)
        programPastTextPaint.color = color(R.color.epg_program_past_text)
        programSelectedTextPaint.color = color(R.color.epg_program_selected_text)
        gapNoInfoTextPaint.color = color(R.color.epg_gap_text_no_info)
        timeTextPaint.color = color(R.color.epg_time_text)
        weekdayTextPaint.color = color(R.color.epg_date_label_text)
        channelTextPaint.color = color(R.color.epg_channel_text)
        timeRangeTextPaint.color = color(R.color.epg_program_time_text)
        timeRangeSelectedTextPaint.color = color(R.color.epg_program_selected_text)
        // Sombreado muy sutil del texto de la celda seleccionada (solo esos dos paints).
        val shadowRadius = resources.displayMetrics.density * 1.5f
        val shadowDy = resources.displayMetrics.density * 0.75f
        programSelectedTextPaint.setShadowLayer(shadowRadius, 0f, shadowDy, 0x55000000)
        timeRangeSelectedTextPaint.setShadowLayer(shadowRadius, 0f, shadowDy, 0x55000000)
        nowBadgeTextPaint.color = color(R.color.epg_now_badge_text)
        programStrokePaint.color = color(R.color.epg_program_stroke)
        channelTilePaint.color = color(R.color.epg_channel_tile)
        timeTickPaint.color = color(R.color.epg_time_tick)
    }

    // ------------------------------------------------------------------ estado de navegación (Fase 2)

    /**
     * Aplica el estado del controlador: viewport y selección. El View solo pinta; no decide scroll
     * ni selección. Un estado igual no repinta.
     */
    fun applyState(state: EpgNavigationState) {
        if (state.viewport == viewport && state.selection == selection) return
        viewport = state.viewport
        selection = state.selection
        invalidate()
    }

    // ------------------------------------------------------------------ scroll (dos ejes independientes)

    /** Desplaza el TIEMPO. No toca `scrollYPx`. Devuelve los px realmente desplazados. */
    fun scrollHorizontallyBy(dxPx: Int): Int {
        val target = clampScrollX(viewport.scrollXPx + dxPx)
        val applied = target - viewport.scrollXPx
        if (applied != 0) {
            viewport = viewport.copy(scrollXPx = target)
            invalidate()
        }
        return applied
    }

    /** Desplaza las FILAS. No toca `scrollXPx` ni el origen temporal. Devuelve los px realmente desplazados. */
    fun scrollVerticallyBy(dyPx: Int): Int {
        val target = clampScrollY(viewport.scrollYPx + dyPx)
        val applied = target - viewport.scrollYPx
        if (applied != 0) {
            viewport = viewport.copy(scrollYPx = target)
            invalidate()
        }
        return applied
    }

    /** Coloca el borde izquierdo del área de programas en [timeMs] (p. ej. "ir al directo"). Solo horizontal. */
    fun scrollToTime(timeMs: Long) {
        scrollHorizontallyBy(geometry.xFromTime(timeMs) - viewport.scrollXPx)
    }

    /** Coloca la fila [rowIndex] en la parte superior del área. Solo vertical. */
    fun scrollToRow(rowIndex: Int) {
        scrollVerticallyBy(geometry.rowTop(rowIndex) - viewport.scrollYPx)
    }

    /** Intervalo de tiempo visible en el área de programas. */
    fun visibleTimeRange() = geometry.timeRangeOf(viewport)

    /** Filas visibles (índices), según la geometría. */
    fun visibleRows(): IntRange = geometry.visibleRows(viewport, data.rowCount)

    /** X en pantalla de un instante (columna de canal incluida). Lo usan tests y el harness. */
    fun screenXOf(timeMs: Long): Int = config.channelColumnWidthPx + geometry.xFromTime(timeMs) - viewport.scrollXPx

    /** X en pantalla del indicador de "ahora", o null si "ahora" no está en el viewport. */
    fun nowIndicatorScreenX(): Int? {
        val now = clock()
        val range = geometry.timeRangeOf(viewport)
        return if (range.contains(now)) screenXOf(now) else null
    }

    /**
     * Rect en coordenadas de este View del programa seleccionado, o null si no hay selección
     * visible (hueco, fuera de rango). Misma fórmula que [drawRow]/[drawProgram], sin dibujar nada:
     * para anclar overlays (p. ej. el menú de un programa futuro) sin duplicar la geometría.
     */
    /** Borde izquierdo (en px, relativo al View) de la zona de programas, tras la columna de canales. */
    fun programAreaLeftPx(): Int = config.channelColumnWidthPx

    fun selectedProgramScreenRect(): Rect? {
        val selection = selection ?: return null
        val program = navigator.programAt(selection) ?: return null
        val columnWidth = config.channelColumnWidthPx
        val barHeight = config.timeBarHeightPx
        val left = columnWidth + geometry.xFromTime(program.startMs) - viewport.scrollXPx
        val right = columnWidth + geometry.xFromTime(program.endMs) - viewport.scrollXPx - config.programHorizontalGapPx
        if (right <= left) return null
        val top = barHeight + geometry.rowTop(selection.rowIndex) - viewport.scrollYPx + config.programVerticalInsetPx
        val bottom = top + config.programCellHeightPx
        return Rect(left, top, right, bottom)
    }

    // El acotado del scroll es el mismo del navegador (una sola definición).
    private fun clampScrollX(x: Int): Int = navigator.clampViewport(viewport.copy(scrollXPx = x)).scrollXPx

    private fun clampScrollY(y: Int): Int = navigator.clampViewport(viewport.copy(scrollYPx = y)).scrollYPx

    private fun clampAndInvalidate() {
        viewport = navigator.clampViewport(viewport)
        invalidate()
    }

    // ------------------------------------------------------------------ ciclo de vida

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val areaWidth = (w - config.channelColumnWidthPx).coerceAtLeast(1)
        val areaHeight = (h - config.timeBarHeightPx).coerceAtLeast(1)
        // Cambiar de tamaño conserva el scroll (mismo instante a la izquierda, misma fila arriba).
        viewport = viewport.copy(widthPx = areaWidth, heightPx = areaHeight)
        clampAndInvalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(nowTick, config.nowTickMs)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(nowTick)
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ dibujo

    override fun onDraw(canvas: Canvas) {
        val started = System.nanoTime()
        stats.reset()
        val width = width
        val height = height
        val columnWidth = config.channelColumnWidthPx
        val barHeight = config.timeBarHeightPx
        val nowMs = clock()
        resolveFrameSelection()

        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)

        if (data.rowCount > 0) {
            val visible = geometry.timeRangeOf(viewport)
            val firstRow = geometry.rowIndexAt(viewport.scrollYPx).coerceIn(0, data.rowCount - 1)
            val lastRow = geometry.rowIndexAt(viewport.bottomPx - 1).coerceIn(0, data.rowCount - 1)
            stats.firstRow = firstRow
            stats.lastRow = lastRow

            // 1) Área de programas (recortada): divisiones, programas, huecos.
            var sectionStart = System.nanoTime()
            canvas.save()
            canvas.clipRect(columnWidth, barHeight, width, height)
            if (config.drawTimelineDividers) drawDividers(canvas, visible.startMs, visible.endMs, barHeight, height)
            for (row in firstRow..lastRow) {
                drawRow(canvas, row, visible.startMs, visible.endMs, nowMs, columnWidth, barHeight)
                stats.rowsDrawn++
            }
            canvas.restore()
            stats.rowsNanos = System.nanoTime() - sectionStart
            sectionStart = System.nanoTime()

            // 2) Columna de canal, opaca, encima de lo que asoma por la izquierda.
            canvas.drawRect(0f, barHeight.toFloat(), columnWidth.toFloat(), height.toFloat(), channelColumnPaint)
            canvas.save()
            canvas.clipRect(0, barHeight, columnWidth, height)
            for (row in firstRow..lastRow) drawChannel(canvas, row, barHeight)
            canvas.restore()
            stats.channelNanos = System.nanoTime() - sectionStart
            sectionStart = System.nanoTime()

            // 3) Barra de horas (misma fórmula que las celdas).
            canvas.drawRect(0f, 0f, width.toFloat(), barHeight.toFloat(), timeBarPaint)
            canvas.save()
            canvas.clipRect(columnWidth, 0, width, barHeight)
            drawTimeBar(canvas, visible.startMs, visible.endMs, columnWidth, barHeight)
            canvas.restore()
            if (config.drawWeekdayLabel && columnWidth > 0) {
                val baseline = barHeight / 2f + weekdayTextBaselineOffset
                canvas.drawText(textCache.dateLabel(visible.startMs), columnWidth / 2f, baseline, weekdayTextPaint)
            }
            stats.timeBarNanos = System.nanoTime() - sectionStart

            // 4) Indicador de "ahora": geometría, no una copia. Línea roja + etiqueta con la hora (referencia).
            if (visible.contains(nowMs)) {
                val x = (columnWidth + geometry.xFromTime(nowMs) - viewport.scrollXPx).toFloat()
                canvas.drawLine(x, 0f, x, height.toFloat(), nowLinePaint)
                drawNowBadge(canvas, x, nowMs, columnWidth, barHeight)
            }
        }

        stats.drawNanos = System.nanoTime() - started
        stats.frames++
    }

    private fun drawDividers(canvas: Canvas, visibleStartMs: Long, visibleEndMs: Long, top: Int, bottom: Int) {
        val unit = config.timelineLabelUnitMs
        var t = Math.floorDiv(visibleStartMs, unit) * unit
        while (t < visibleEndMs) {
            val x = (config.channelColumnWidthPx + geometry.xFromTime(t) - viewport.scrollXPx).toFloat()
            canvas.drawLine(x, top.toFloat(), x, bottom.toFloat(), dividerPaint)
            t += unit
        }
    }

    /**
     * Barra de horas: etiqueta en negrita centrada SOBRE cada hora en punto y, debajo, una marca
     * vertical de 2×15 dp exactamente en el tick. Misma fórmula que las celdas.
     */
    private fun drawTimeBar(canvas: Canvas, visibleStartMs: Long, visibleEndMs: Long, columnWidth: Int, barHeight: Int) {
        val unit = config.timelineLabelUnitMs
        val tick = config.timeTickHeightPx.coerceAtMost(barHeight)
        // Texto en la parte superior (sobre la marca); si no hay marca, centrado en la barra.
        val textArea = if (tick > 0) barHeight - tick else barHeight
        val baseline = textArea / 2f + timeTextBaselineOffset
        // Un tramo antes del inicio para que la etiqueta parcial de la izquierda también se vea.
        var t = Math.floorDiv(visibleStartMs, unit) * unit - unit
        while (t < visibleEndMs) {
            val x0 = columnWidth + geometry.xFromTime(t) - viewport.scrollXPx
            val x1 = columnWidth + geometry.xFromTime(t + unit) - viewport.scrollXPx
            val x = when {
                config.timeLabelsLeftAligned -> (x0 + config.programTextPaddingPx).toFloat()
                tick > 0 -> x0.toFloat()          // referencia: centrada sobre el tick de la hora
                else -> (x0 + x1) / 2f            // alternativa: centrada en el tramo
            }
            canvas.drawText(textCache.timeLabel(t), x, baseline, timeTextPaint)
            if (tick > 0) {
                val half = config.timeTickWidthPx / 2f
                canvas.drawRect(x0 - half, (barHeight - tick).toFloat(), x0 + half, barHeight.toFloat(), timeTickPaint)
            }
            stats.labelsDrawn++
            t += unit
        }
    }

    /** Etiqueta roja redondeada con la hora actual, centrada sobre la línea de "ahora" (referencia). */
    private fun drawNowBadge(canvas: Canvas, nowX: Float, nowMs: Long, columnWidth: Int, barHeight: Int) {
        val h = config.nowBadgeHeightPx.coerceAtMost(barHeight)
        if (h <= 0) return
        val w = config.nowBadgeWidthPx.toFloat()
        var left = nowX - w / 2f
        left = left.coerceIn(columnWidth.toFloat(), (width - w).coerceAtLeast(columnWidth.toFloat()))
        val top = ((barHeight - h) / 2f).coerceAtLeast(0f)
        rect.set(left, top, left + w, top + h)
        canvas.drawRoundRect(rect, config.nowBadgeRadiusPx, config.nowBadgeRadiusPx, nowPaint)
        val dp = resources.displayMetrics.density
        canvas.drawCircle(nowX, top - 3f * dp, 3f * dp, nowDotPaint)
        val label = textCache.nowLabel(nowMs)
        val baseline = top + h / 2f + nowBadgeTextBaselineOffset
        canvas.drawText(label, 0, label.length, left + w / 2f, baseline, nowBadgeTextPaint)
    }

    /**
     * Celda de canal (referencia): baldosa redondeada gris azulado, con el logo (ya decodificado)
     * centrado y a escala dentro; si no hay logo, el nombre centrado en la baldosa.
     */
    private fun drawChannel(canvas: Canvas, row: Int, barHeight: Int) {
        val channel = data.channelAt(row)
        val top = barHeight + geometry.rowTop(row) - viewport.scrollYPx
        val tileW = config.channelTileWidthPx.coerceAtMost(config.channelColumnWidthPx - config.channelTileMarginStartPx).coerceAtLeast(1)
        val tileH = config.channelTileHeightPx.coerceAtMost(config.rowHeightPx)
        val tileLeft = config.channelTileMarginStartPx.toFloat()
        val tileTop = top + (config.rowHeightPx - tileH) / 2f
        rect.set(tileLeft, tileTop, tileLeft + tileW, tileTop + tileH)
        canvas.drawRoundRect(rect, config.channelTileRadiusPx, config.channelTileRadiusPx, channelTilePaint)
        val logo = channel.logoUrl?.takeIf { it.isNotBlank() }?.let { url -> logoProvider?.invoke(url) }
        if (logo != null) {
            val pad = config.channelLogoPaddingPx.toFloat()
            val boxW = tileW - 2 * pad
            val boxH = tileH - 2 * pad
            val scale = minOf(boxW / logo.width, boxH / logo.height, 1f)
            val w = logo.width * scale
            val h = logo.height * scale
            val left = tileLeft + pad + (boxW - w) / 2f
            val topL = tileTop + pad + (boxH - h) / 2f
            logoRect.set(left, topL, left + w, topL + h)
            canvas.drawBitmap(logo, null, logoRect, logoPaint)
        } else {
            val baseline = tileTop + tileH / 2f + channelTextBaselineOffset
            val available = tileW - 2 * config.channelLogoPaddingPx
            val text = textCache.title(CHANNEL_TEXT_KEY_BASE - row, channel.name, available, channelTextPaint)
            canvas.drawText(text, 0, text.length, tileLeft + tileW / 2f, baseline, channelTextPaint)
        }
        // Insignia (candado de control parental o catch-up): borde izquierdo, centrada
        // verticalmente, sin mover el logo/nombre. Un mismo hueco para las dos -- si un canal
        // tiene ambas a la vez, el candado manda (bloqueado es la información más importante).
        val badgeIcon = when {
            parentalLockIcon != null && parentalLockProvider?.invoke(channel.id) == true -> parentalLockIcon
            catchupIcon != null && catchupProvider?.invoke(channel.id) == true -> catchupIcon
            else -> null
        }
        if (badgeIcon != null) {
            val size = config.catchupBadgeSizePx
            val left = tileLeft.toInt()
            val topBadge = (tileTop + (tileH - size) / 2f).toInt()
            catchupBadgeRect.set(left, topBadge, left + size, topBadge + size)
            badgeIcon.bounds = catchupBadgeRect
            badgeIcon.draw(canvas)
        }
    }

    private fun drawRow(
        canvas: Canvas,
        row: Int,
        visibleStartMs: Long,
        visibleEndMs: Long,
        nowMs: Long,
        columnWidth: Int,
        barHeight: Int
    ) {
        val programs = data.programsAt(row)
        val top = barHeight + geometry.rowTop(row) - viewport.scrollYPx + config.programVerticalInsetPx
        val bottom = top + config.programCellHeightPx
        geometry.forEachVisibleProgram(programs, visibleStartMs, visibleEndMs) { program ->
            drawProgram(canvas, program, top.toFloat(), bottom.toFloat(), nowMs, columnWidth)
            stats.programsDrawn++
        }
        // Selección en un hueco: cursor sobre el intervalo vacío (la selección sigue siendo válida).
        if (row == frameSelectedRow && frameSelectedProgramId < 0 && frameGapEndMs > frameGapStartMs &&
            frameGapEndMs > visibleStartMs && frameGapStartMs < visibleEndMs
        ) {
            val left = (columnWidth + geometry.xFromTime(frameGapStartMs) - viewport.scrollXPx).toFloat()
            val right = (columnWidth + geometry.xFromTime(frameGapEndMs) - viewport.scrollXPx - config.programHorizontalGapPx).toFloat()
            if (right > left) {
                rect.set(left, top.toFloat(), right, bottom.toFloat())
                canvas.drawRoundRect(rect, config.programCornerRadiusPx, config.programCornerRadiusPx, selectionGapBorderPaint)
                stats.selectedGapDrawn = true
            }
        }
    }

    /** Resuelve la selección UNA vez por frame: programa bajo `(fila, instante)` o hueco. */
    private fun resolveFrameSelection() {
        val selection = selection
        frameSelectedRow = selection?.rowIndex ?: -1
        frameSelectedProgramId = -1L
        frameGapStartMs = 0L
        frameGapEndMs = 0L
        if (selection == null) return
        val program = navigator.programAt(selection)
        if (program != null) {
            frameSelectedProgramId = program.id
        } else {
            navigator.gapAt(selection)?.let { gap ->
                frameGapStartMs = gap.startMs
                frameGapEndMs = gap.endMs
            }
        }
    }

    private fun drawProgram(canvas: Canvas, program: EpgProgramItem, top: Float, bottom: Float, nowMs: Long, columnWidth: Int) {
        val startX = columnWidth + geometry.xFromTime(program.startMs) - viewport.scrollXPx
        val endX = columnWidth + geometry.xFromTime(program.endMs) - viewport.scrollXPx
        val left = startX.toFloat()
        val right = (endX - config.programHorizontalGapPx).toFloat()
        if (right <= left) return
        rect.set(left, top, right, bottom)

        val isGap = program.isGap
        val isSelected = program.id == frameSelectedProgramId
        val isCurrent = !isGap && program.range.contains(nowMs)
        val isPast = !isGap && program.endMs <= nowMs
        val fill = when {
            isSelected -> selectionPaint
            isGap -> gapPaint
            isCurrent -> programCurrentPaint
            isPast -> programPastPaint
            else -> programPaint
        }
        val radius = config.programCornerRadiusPx
        // Selección con degradado VERTICAL (arriba claro, abajo oscuro). El horizontal dependía del
        // trozo visible del programa y volvía ilegible el texto en los que estaban a punto de terminar;
        // el vertical solo depende del alto de la fila, que es fijo.
        if (isSelected) {
            selectionPaint.shader = LinearGradient(
                0f, top, 0f, bottom, selectionTopColor, selectionBottomColor, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, radius, radius, fill)
        when {
            isSelected -> {
                canvas.drawRoundRect(rect, radius, radius, selectionBorderPaint)
                stats.selectedProgramId = program.id
            }
            isCurrent -> canvas.drawRoundRect(rect, radius, radius, programCurrentBorderPaint)
            // Referencia: trazo de 1 dp gris claro alrededor de cada celda con programa.
            !isGap && config.programStrokeWidthPx > 0f -> canvas.drawRoundRect(rect, radius, radius, programStrokePaint)
        }

        // Texto: empieza en el borde visible de la celda (nunca detrás de la columna de canal).
        val textLeft = maxOf(left, columnWidth.toFloat()) + config.programTextPaddingPx
        val available = (right - config.programTextPaddingPx - textLeft).toInt()
        if (available < config.minTextCellWidthPx) return
        val paint = when {
            isSelected -> programSelectedTextPaint
            isGap -> gapNoInfoTextPaint
            isPast -> programPastTextPaint
            else -> programTextPaint
        }
        val title = if (isGap) gapTitle else program.title
        val text = textCache.title(program.id, title, available, paint)
        if (isGap || !config.drawProgramTimeRange) {
            val baseline = (top + bottom) / 2f + programTextBaselineOffset
            canvas.drawText(text, 0, text.length, textLeft, baseline, paint)
            return
        }
        // Referencia: dos líneas centradas en vertical, título (14 sp) y horario "HH:mm - HH:mm" (12 sp).
        val rangePaint = if (isSelected) timeRangeSelectedTextPaint else timeRangeTextPaint
        val block = programLineHeight + timeRangeLineHeight
        val blockTop = (top + bottom) / 2f - block / 2f
        val titleBaseline = blockTop - programTextPaint.ascent()
        canvas.drawText(text, 0, text.length, textLeft, titleBaseline, paint)
        // Recortado al ancho de la celda con "…", igual que el título (antes se salía del recuadro).
        val range = textCache.timeRangeFitted(program.id, program.startMs, program.endMs, available, rangePaint)
        val rangeBaseline = blockTop + programLineHeight - timeRangeTextPaint.ascent()
        canvas.drawText(range, 0, range.length, textLeft, rangeBaseline, rangePaint)
    }

    private companion object {
        /** Claves negativas para los nombres de canal en la misma caché de textos (ids de programa son ≥ 0). */
        const val CHANNEL_TEXT_KEY_BASE = -1L
    }
}
