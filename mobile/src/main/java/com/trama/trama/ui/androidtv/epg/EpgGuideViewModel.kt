package com.trama.trama.ui.androidtv.epg

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.ui.androidtv.epg.data.EpgChannelSource
import com.trama.trama.ui.androidtv.epg.data.EpgGuideSession
import com.trama.trama.ui.androidtv.epg.data.EpgGuideSnapshot
import com.trama.trama.ui.androidtv.epg.data.EpgProgramSource
import com.trama.trama.ui.androidtv.epg.data.EpgRefSource
import com.trama.trama.ui.androidtv.epg.data.EpgSourceChannel
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import com.trama.trama.ui.androidtv.epg.navigation.EpgDirection
import com.trama.trama.ui.androidtv.epg.navigation.EpgMove
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigationController
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigationState
import com.trama.trama.ui.androidtv.epg.render.EpgLogoCache
import com.trama.trama.ui.player.model.ActiveChannelState
import com.trama.trama.ui.player.model.LastChannelPick
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Guía EPG canvas, Fase 4: ciclo de vida PRODUCTIVO de la guía. Posee la [EpgGuideSession] (datos),
 * el [EpgNavigationController] (selección `(fila, instante)` + viewport) y la caché de logos, y los
 * mantiene vivos mientras la Activity de TV exista: `guía → reproductor → volver` y `TV → otra
 * sección → TV` conservan canal, instante, scroll y datos ya cargados sin reconstruir nada.
 *
 * No decide nada de foco Android ni de dibujo: el fragment aplica `state` y `snapshots` al Canvas.
 */
class EpgGuideViewModel(
    initialConfig: EpgGuideConfig,
    channels: EpgChannelSource,
    refs: EpgRefSource,
    programs: EpgProgramSource,
    private val categoryId: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    logoCacheBytes: Int = 8 * 1024 * 1024,
    private val log: (String, Map<String, Any?>) -> Unit = { _, _ -> }
) : ViewModel() {

    /**
     * [initialConfig] tal cual hasta que se conoce el alto real de la rejilla -- entonces
     * [createControllerIfReady] lo sustituye por una copia con [EpgGuideConfig.rowHeightPx]
     * recalculado para que [EpgGuideConfig.visibleRowCountTarget] filas llenen ese alto exactas,
     * sin cortar ninguna (ver [rowHeightForViewport]). El resto de la configuración (anchos, tamaños
     * de logo/texto...) no depende del alto de fila y no cambia.
     */
    var config: EpgGuideConfig = initialConfig
        private set
    val session = EpgGuideSession(config, channels, refs, programs, viewModelScope, dispatcher, log)
    val logoCache = EpgLogoCache(logoCacheBytes)

    private var controller: EpgNavigationController? = null
    private val _state = MutableStateFlow<EpgNavigationState?>(null)
    /** Estado de navegación a pintar (null hasta que hay viewport y datos). */
    val state: StateFlow<EpgNavigationState?> = _state.asStateFlow()
    val snapshots: StateFlow<EpgGuideSnapshot> get() = session.snapshots

    /** Avisa al fragment de que [config] cambió (alto de fila recalculado) para que reconfigure el
     *  Canvas -- éste no observa [config] solo, ya que la mayoría de sus cambios de estado van por
     *  [state]/[snapshots], no por reconfiguración completa. */
    var onConfigChanged: ((EpgGuideConfig) -> Unit)? = null

    /** Instante fijado la primera vez que se abre la guía (evita saltos si se reabre). */
    private var openedAtMs: Long? = null
    private var pendingViewport: EpgViewport? = null

    /** Programa activado con OK (fila, programa, canal fuente); lo consume el fragment para reproducir. */
    var onProgramActivated: ((rowIndex: Int, program: EpgProgramItem, source: EpgSourceChannel?) -> Unit)? = null

    init {
        viewModelScope.launch(dispatcher) {
            session.snapshots.collect { snapshot -> onSnapshot(snapshot) }
        }
    }

    /**
     * Categoría que la guía está mostrando. Vive AQUÍ y no en el fragment: este ViewModel (y con
     * él la sesión, con los canales ya cargados de esa categoría) sobrevive a salir de la guía y
     * volver, pero el fragment se recrea. Cuando este dato estaba en el fragment, al volver se veían
     * los canales de la última categoría (p. ej. Deportes) con "Todos los canales" marcado en el
     * menú, porque la pantalla nueva arrancaba con su valor por defecto.
     */
    var activeCategoryId: String = categoryId
        private set

    /** Cambia de categoría. `false` si ya era la activa (no se recarga nada). */
    fun selectCategory(id: String): Boolean {
        if (id == activeCategoryId) return false
        activeCategoryId = id
        session.restart(id, selection?.instantMs ?: clock())
        return true
    }

    /** Idempotente: la sesión arranca una vez; volver a la guía no la reinicia. */
    fun open() {
        if (openedAtMs != null) return
        val now = clock()
        openedAtMs = now
        // Abre en el grupo desde el que se ve el último canal y lo marca (ver [alignToActiveChannel]).
        ActiveChannelState.channel.value?.let {
            activeCategoryId = ActiveChannelState.guideCategoryId ?: categoryId
            pendingActiveAlign = true
        }
        session.start(activeCategoryId, now)
        // DESPUÉS de start: start reinicia la sesión (borra filas e invalida la búsqueda); si el canal
        // se revelaba antes, el reinicio abortaba la carga y un canal lejano nunca se alcanzaba.
        ActiveChannelState.channel.value?.let { session.revealChannel(it.channelId) }
    }

    /**
     * Vuelve a la posición inicial de la guía: categoría de partida, primera fila, instante actual,
     * sin desplazamiento. Solo lo pide el ciclo de vida cuando el televisor se suspende con un
     * canal PROTEGIDO en reproducción (ver `AppLifecycle`): la guía no debe quedarse señalando ese
     * canal. La navegación normal, HOME o salir y volver a la guía no pasan por aquí.
     *
     * No hay estado nuevo: se descarta el controlador y se vuelve a crear por el camino de siempre
     * ([createControllerIfReady]), conservando el tamaño del área que ya se conocía (la vista puede
     * seguir viva y no volvería a informarlo).
     */
    fun resetToInitialPosition() {
        if (openedAtMs == null) return // la guía aún no se ha abierto: ya está en su posición inicial
        val now = clock()
        openedAtMs = now
        isFollowingLive = true
        leftWhileExploringAtMs = null
        controller?.let { c ->
            pendingViewport = EpgViewport(0, 0, c.viewport.widthPx, c.viewport.heightPx)
        }
        controller = null
        _state.value = null
        if (activeCategoryId != categoryId) {
            activeCategoryId = categoryId
            session.restart(categoryId, now) // al llegar sus canales, onSnapshot crea el controlador
        } else {
            createControllerIfReady()
        }
    }

    val selectedProgram: EpgProgramItem? get() = controller?.selectedProgram
    val selection get() = controller?.selection
    val geometry: EpgGeometry? get() = controller?.geometry

    /**
     * El fragment informa del área de programas en px. La primera vez crea el controlador (fila 0,
     * instante = apertura); después solo re-acota. Recrear la vista NO reinicia la selección.
     */
    fun onViewportSize(widthPx: Int, heightPx: Int) {
        val c = controller
        if (c != null) {
            c.onViewportSizeChanged(widthPx, heightPx)
            return
        }
        pendingViewport = EpgViewport(0, 0, widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1))
        createControllerIfReady()
    }

    /**
     * Modo directo: la selección sigue al reloj ([followLive]) en el canal elegido. Es el modo al
     * abrir la guía y al volver al directo; ←/→ (explorar) lo apaga y la guía se queda quieta donde
     * el usuario la dejó. ↑/↓ no lo cambian. Vive aquí, como la selección, para sobrevivir a que el
     * fragment se recree.
     */
    var isFollowingLive: Boolean = true
        private set

    /** Cuándo se salió de la guía estando explorando (null si no aplica); ver [onGuideShown]. */
    private var leftWhileExploringAtMs: Long? = null

    /** El reloj real permite que ↑/↓ siga el directo cuando la selección ya estaba en directo (ver
     *  [EpgNavigator.moveVertical]); en cualquier otro caso el comportamiento no cambia. */
    fun move(direction: EpgDirection): EpgMove? {
        val move = controller?.move(direction, nowMs = clock()) ?: return null
        pendingActiveAlign = false // el usuario ya navega: no se le recoloca la selección
        val horizontal = direction == EpgDirection.LEFT || direction == EpgDirection.RIGHT
        if (horizontal && !move.blocked) isFollowingLive = false
        return move
    }

    /** Vuelve al directo en la MISMA fila (canal) y reactiva el seguimiento del reloj. */
    fun jumpToNow() {
        controller?.jumpToInstant(clock())
        isFollowingLive = true
        leftWhileExploringAtMs = null
    }

    /** Selector "Hoy": salta a un instante cualquiera (p. ej. inicio de ayer/mañana). */
    fun jumpToInstant(instantMs: Long) {
        controller?.jumpToInstant(instantMs)
        isFollowingLive = false
    }

    /**
     * Avance del directo: misma fila, instante = reloj; el scroll solo se recoloca cuando hace falta
     * (ver [EpgNavigator.followInstant]). Sin efecto fuera del modo directo. Lo llama el fragment
     * cuando es seguro (sin teclas recientes ni menús abiertos).
     */
    fun followLive() {
        if (!isFollowingLive) return
        controller?.followInstant(clock(), config.liveFollowRealignAfterMs)
    }

    /**
     * Cuánto esperar hasta el próximo [followLive]: el final del programa seleccionado (para que el
     * cursor y la cabecera cambien en el momento exacto), con [EpgGuideConfig.nowTickMs] de tope.
     */
    fun msUntilNextLiveUpdate(): Long {
        val now = clock()
        val untilEnd = selectedProgram?.endMs?.let { it - now }?.takeIf { it > 0 } ?: Long.MAX_VALUE
        // El fin del programa es exclusivo: un pequeño margen garantiza que ya ha terminado al llegar.
        return (minOf(config.nowTickMs, untilEnd + LIVE_BOUNDARY_SLACK_MS)).coerceAtLeast(LIVE_BOUNDARY_SLACK_MS)
    }

    /** La guía deja de verse (reproductor, otra sección, HOME...). */
    fun onGuideHidden() {
        leftWhileExploringAtMs = if (isFollowingLive) null else clock()
    }

    /**
     * La guía vuelve a verse. En directo se pone al día al instante. Explorando, se respeta la
     * posición si la ausencia fue corta ([EpgGuideConfig.explorationKeepPositionMs]); si no, directo
     * en el mismo canal.
     */
    fun onGuideShown() {
        val leftAt = leftWhileExploringAtMs
        leftWhileExploringAtMs = null
        alignToActiveChannel()
        if (!isFollowingLive) {
            if (leftAt != null && clock() - leftAt >= config.explorationKeepPositionMs) jumpToNow()
            return
        }
        followLive()
    }

    /** OK: programa del `(fila, instante)`; en hueco no ocurre nada. */
    fun activate(): EpgProgramItem? = controller?.activate()

    fun sourceChannelAt(rowIndex: Int): EpgSourceChannel? = session.sourceChannel(rowIndex)

    private fun onSnapshot(snapshot: EpgGuideSnapshot) {
        val c = controller
        if (c == null) {
            createControllerIfReady()
        } else {
            c.updateData(snapshot)
            reportVisibleRows(c)
            if (pendingActiveAlign) tryAlignToActiveChannel(snapshot, c)
        }
    }

    /**
     * Fila del canal activo global en [snapshot], o 0 si no está cargado en ella. Si el activo está
     * bloqueado por control parental NUNCA se señala: se señala el siguiente sin bloquear, de forma
     * cíclica ([LastChannelPick]).
     */
    private fun activeChannelRow(snapshot: EpgGuideSnapshot): Int =
        effectiveActiveRow(snapshot).coerceAtLeast(0)

    private fun effectiveActiveRow(snapshot: EpgGuideSnapshot): Int {
        val active = ActiveChannelState.channel.value ?: return -1
        return LastChannelPick.indexOfEffective(snapshot.rowCount, snapshot.rowIndexOf(active.channelId)) {
            snapshot.channelAt(it).id in blockedChannelKeys
        }
    }

    private var blockedChannelKeys: Set<String> = emptySet()

    /** Canales bloqueados (los mismos que pinta el candado). Si cambian, se recoloca la selección. */
    fun setBlockedChannelKeys(keys: Set<String>) {
        if (keys == blockedChannelKeys) return
        blockedChannelKeys = keys
        val c = controller ?: return
        if (ActiveChannelState.channel.value == null || !isFollowingLive) return
        pendingActiveAlign = true
        tryAlignToActiveChannel(session.snapshots.value, c)
    }

    /** Hay que colocar la selección en el canal activo en cuanto aparezca entre las filas cargadas. */
    private var pendingActiveAlign = false

    /** Hora a conservar al recrear el controlador para alinear con el canal activo (null = la de siempre). */
    private var alignInstantMs: Long? = null

    /**
     * Al volver a ver la guía en modo directo, la guía muestra el GRUPO desde el que suena el canal
     * activo (el que fijó el reproductor, "Todos los canales" si no hay) y marca su fila, aunque el
     * canal se haya cambiado desde el reproductor, Inicio, Deportes... Explorando (←/→), se respeta
     * donde el usuario dejó la guía. Devuelve true si cambió de grupo (el fragment actualiza la botonera).
     */
    private fun alignToActiveChannel(): Boolean {
        val active = ActiveChannelState.channel.value ?: return false
        val targetCategory = ActiveChannelState.guideCategoryId ?: categoryId
        if (targetCategory != activeCategoryId) {
            pendingActiveAlign = true
            selectCategory(targetCategory)
            session.revealChannel(active.channelId)
            return true
        }
        val c = controller ?: return false
        val snapshot = session.snapshots.value
        if (snapshot.rowIndexOf(active.channelId) < 0) {
            pendingActiveAlign = true
            session.revealChannel(active.channelId)
        } else {
            pendingActiveAlign = true
            tryAlignToActiveChannel(snapshot, c)
        }
        return false
    }

    private fun tryAlignToActiveChannel(snapshot: EpgGuideSnapshot, c: EpgNavigationController) {
        val active = ActiveChannelState.channel.value
        if (active == null) {
            pendingActiveAlign = false
            return
        }
        val rawRow = snapshot.rowIndexOf(active.channelId)
        val row = effectiveActiveRow(snapshot)
        if (rawRow < 0 || row < 0) {
            // Sin más páginas por cargar y sin el canal: no se espera más.
            if (!snapshot.hasMoreChannels && snapshot.rowCount > 0) pendingActiveAlign = false
            return
        }
        pendingActiveAlign = false
        if (row == c.selection.rowIndex) return
        // Explorando (◄ ►): la fila sigue al canal activo pero se respeta la hora explorada.
        alignInstantMs = if (isFollowingLive) null else c.selection.instantMs
        pendingViewport = EpgViewport(0, 0, c.viewport.widthPx, c.viewport.heightPx)
        controller = null
        _state.value = null
        createControllerIfReady()
    }
    private fun createControllerIfReady() {
        val viewport = pendingViewport ?: return
        val snapshot = session.snapshots.value
        if (snapshot.rowCount == 0) return
        // En directo, el reloj de AHORA (el controlador puede crearse un rato después de abrir).
        val instant = alignInstantMs ?: if (isFollowingLive) clock() else openedAtMs ?: clock()
        alignInstantMs = null
        val adjustedRowHeightPx = rowHeightForViewport(viewport)
        if (adjustedRowHeightPx != config.rowHeightPx) {
            config = config.copy(rowHeightPx = adjustedRowHeightPx)
            onConfigChanged?.invoke(config)
        }
        val geometry = EpgGeometry(snapshot.timelineOriginMs, config.timeScale, config.rowHeightPx)
        // Fila inicial = el canal que suena (fuente única ActiveChannelState); si no está en esta
        // categoría/página, la primera.
        val activeRow = activeChannelRow(snapshot)
        if (activeRow > 0) pendingActiveAlign = false
        val created = EpgNavigationController(config, geometry, snapshot, viewport, instant, activeRow)
        created.onStateChanged = { s -> _state.value = s }
        created.onSelectionChanged = { sel -> session.onSelectionChanged(sel.rowIndex, sel.instantMs); reportVisibleRows(created) }
        created.onProgramActivated = { row, program -> onProgramActivated?.invoke(row, program, session.sourceChannel(row)) }
        controller = created
        pendingViewport = null
        _state.value = created.state
        session.onSelectionChanged(created.selection.rowIndex, created.selection.instantMs)
        reportVisibleRows(created)
    }

    /**
     * [viewport.heightPx] ya es el alto real de la rejilla (Canvas menos la barra de horas, ver
     * [EpgGuideFragment.initUi]) -- repartirlo entre [EpgGuideConfig.visibleRowCountTarget] filas
     * enteras hace que se vean exactas sin cortar ninguna, con el sobrante yendo a cada fila (y, por
     * tanto, a [EpgGuideConfig.programCellHeightPx]) en vez de quedar como un hueco muerto debajo de
     * la última. `channelTileHeightPx` de suelo evita una fila más baja que el propio logo en una
     * rejilla anormalmente pequeña.
     */
    private fun rowHeightForViewport(viewport: EpgViewport): Int {
        val even = viewport.heightPx / config.visibleRowCountTarget
        return even.coerceAtLeast(config.channelTileHeightPx)
    }

    private fun reportVisibleRows(c: EpgNavigationController) {
        val rows = c.geometry.visibleRows(c.viewport, c.data.rowCount)
        if (!rows.isEmpty()) session.onVisibleRows(rows.first, rows.last)
    }

    override fun onCleared() {
        session.close()
        logoCache.clear()
    }

    private companion object {
        const val LIVE_BOUNDARY_SLACK_MS = 250L
    }
}
