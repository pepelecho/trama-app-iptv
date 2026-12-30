package com.trama.trama.ui.androidtv.epg

import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.PopupWindow
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.trama.trama.R
import com.trama.trama.data.local.model.GuideDoubleClickAction
import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.model.tv.TvGuideCategory
import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.databinding.FragmentEpgGuideBinding
import com.trama.trama.parental.ParentalControlEvaluator
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.epg.data.EpgGuideSnapshot
import com.trama.trama.ui.androidtv.epg.data.EpgSourceChannel
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.navigation.EpgBackPolicy
import com.trama.trama.ui.androidtv.epg.render.EpgDurationLabel
import com.trama.trama.ui.androidtv.epg.navigation.EpgDirection
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigationState
import com.trama.trama.ui.androidtv.navigation.emptyStateKeyListener
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.player.CatchupPlaybackLauncher
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Guía EPG canvas, Fase 4: la sección TV real. Fragment FINO: infla el Canvas, aplica el estado del
 * [EpgGuideViewModel] (que vive en la Activity y sobrevive a reproductor y cambios de sección),
 * traduce el D-pad a movimientos del controlador y conecta OK con la reproducción existente.
 *
 *   foco de la app → este Canvas (focusable) → EpgNavigationController → EpgCanvasView
 *
 * La selección sigue siendo `(fila, instante)`; el Canvas solo la pinta. Android no decide foco
 * dentro de la rejilla: todas las teclas de dirección se consumen en el Canvas. ↑ en la primera
 * fila y BACK con foco en el Canvas suben al foco Android real del selector de categorías (ver
 * [focusActiveCategory]); ← en el inicio real de los datos y BACK con foco ya en el selector suben al
 * rail (Activity), igual que en TvOptionsFragment.
 */
class EpgGuideFragment : BaseFragment<FragmentEpgGuideBinding>(FragmentEpgGuideBinding::inflate), BackNavigationConsumer {

    private lateinit var viewModel: EpgGuideViewModel
    private val bridge by lazy { EpgPlaybackBridge(requireAppContainer().playlistRepository) }
    private var openedAt = 0L
    private var firstPaintLogged = false
    private var initialCanvasFocusPending = true
    private var headerProgramId = Long.MIN_VALUE
    private var headerRow = -1
    private var categoryAdapter: EpgCategoryAdapter? = null
    /** La categoría activa la guarda el ViewModel (sobrevive a salir de la guía y volver): ver
     *  [EpgGuideViewModel.activeCategoryId]. */
    private val activeCategoryId: String get() = viewModel.activeCategoryId
    private val zone: ZoneId = ZoneId.systemDefault()
    private val metaDayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    private val metaTimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    private val catchupCache = HashMap<String, Boolean>()
    private val catchupRequested = HashSet<String>()
    /** Claves (mismo formato que [EpgSourceChannel.id]: [ChannelKeyResolver.compositeKey]) de los
     *  canales bloqueados por control parental -- vacío si el control parental no está activo o no
     *  protege canales. Se recalcula en cada [onResume] (barato: una lectura de config, sin I/O de
     *  red) por si el usuario cambió los ajustes de Parental en otra sección y vuelve a la guía. */
    private var parentalBlockedChannelKeys: Set<String> = emptySet()
    /** "Desactivar editor de opciones del canal" (Reproducción), invertido: `true` = doble click
     *  disponible. Habilitado por defecto (ver [AppConfig.disableChannelOptionsEditor]);
     *  refrescado junto a [parentalBlockedChannelKeys] en [refreshConfigDependentState]. */
    private var channelOptionsEditorEnabled = true
    /** Qué abre el doble OK (Opciones > Reproducción > Guía TV); ver [GuideDoubleClickPolicy]. */
    private var doubleClickAction = GuideDoubleClickAction.DEFAULT
    /** Click corto pendiente de ejecutarse como "reproducir" si no llega un segundo click a
     *  tiempo -- ver [onShortClick]. */
    private var pendingSingleClickRunnable: Runnable? = null
    private var lastShortClickAtMs = 0L
    private var descriptionPopup: PopupWindow? = null
    /** Última tecla recibida por el Canvas (uptime): el seguimiento del directo espera a que el
     *  mando lleve un rato quieto -- ver [onLiveTick]. */
    private var lastGuideKeyAtMs = 0L
    /** Avance del modo directo; se reprograma en cada cambio de estado ([scheduleLiveTick]). */
    private val liveTickRunnable = Runnable { onLiveTick() }
    private var liveTickEnabled = false
    private var longPressPending = false
    private val longPressRunnable = Runnable { longPressPending = false; showProgramDescription() }

    override fun initComponents() {
        viewModel = ViewModelProvider(requireActivity(), requireAppContainer().epgGuideViewModelFactory())[EpgGuideViewModel::class.java]
        openedAt = EpgMetrics.now()
    }

    override fun initUi() {
        val canvas = binding.epgCanvas
        // La caché vive en el ViewModel de la Activity: fallos/cargas en vuelo de una visita
        // anterior no deben bloquear logos en esta. Los bitmaps ya cargados se conservan.
        viewModel.logoCache.resetRequestState()
        canvas.configure(viewModel.config, ZoneId.systemDefault())
        canvas.logoProvider = { url -> viewModel.logoCache.get(url) }
        canvas.catchupProvider = { channelId -> catchupCache[channelId] == true }
        canvas.parentalLockProvider = { channelId -> channelId in parentalBlockedChannelKeys }
        canvas.setOnKeyListener { _, keyCode, event -> onKey(keyCode, event) }
        // Sin canales, el mensaje es lo único enfocable (como en Grabaciones): IZQUIERDA lleva al menú.
        binding.epgEmptyState.setOnKeyListener(emptyStateKeyListener { (activity as? TvMainActivity)?.focusRailMenu() })
        // El alto de fila real (viewModel.config.rowHeightPx) no se conoce hasta el primer layout
        // del Canvas (ver el listener de abajo) -- cuando el ViewModel lo recalcula hay que
        // reconfigurar el Canvas con el config nuevo, o seguiría dibujando con el alto de
        // resources/fallback.
        viewModel.onConfigChanged = { newConfig -> bindingOrNull?.epgCanvas?.configure(newConfig, ZoneId.systemDefault()) }
        setUpCategoryList()
        canvas.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = r - l
            val h = b - t
            if (w <= 0 || h <= 0) return@addOnLayoutChangeListener
            viewModel.onViewportSize(
                (w - viewModel.config.channelColumnWidthPx).coerceAtLeast(1),
                (h - viewModel.config.timeBarHeightPx).coerceAtLeast(1)
            )
        }
        viewModel.onProgramActivated = { _, program, source ->
            if (source != null) onProgramActivated(program, source)
        }
        viewModel.open()
        categoryAdapter?.setActiveCategory(viewModel.activeCategoryId)
        refreshConfigDependentState()
        EpgMetrics.log("EPG4", null, "phase" to "open", "hasState" to (viewModel.state.value != null), "rows" to viewModel.snapshots.value.rowCount)
        observe()
    }

    /** Recalcula el estado que depende de AppConfig y no cambia con la selección: qué canales
     *  están bloqueados por control parental ([parentalBlockedChannelKeys]) y si el editor de
     *  opciones del canal ([channelOptionsEditorEnabled]) está disponible -- barato (una lectura
     *  de config en memoria, sin red), así que se llama tanto al abrir la guía como en cada
     *  [onResume] por si el usuario tocó Parental o Reproducción en otra sección. */
    private fun refreshConfigDependentState() {
        viewLifecycleOwner.lifecycleScope.launch {
            val config = requireAppContainer().configRepository.currentConfig()
            doubleClickAction = config.guideDoubleClickAction
            val blocked = ParentalControlEvaluator.activeBlockedChannelKeys(config)
            if (blocked == parentalBlockedChannelKeys) return@launch
            parentalBlockedChannelKeys = blocked
            viewModel.setBlockedChannelKeys(blocked)
            bindingOrNull?.epgCanvas?.invalidate()
        }
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.snapshots.collect { applySnapshot(it) } }
                launch { viewModel.state.collect { state -> if (state != null) applyState(state) } }
            }
        }
    }

    private fun applySnapshot(snapshot: EpgGuideSnapshot) {
        val canvas = bindingOrNull?.epgCanvas ?: return
        applyEmptyState(snapshot)
        canvas.setData(snapshot)
        viewModel.state.value?.let { canvas.applyState(it) }
        requestLogos(snapshot)
        requestCatchupFlags(snapshot)
        renderHeader()
        if (!firstPaintLogged && snapshot.rowCount > 0 && (0 until snapshot.rowCount).any { snapshot.programsAt(it).isNotEmpty() }) {
            firstPaintLogged = true
            EpgMetrics.log("EPG4", EpgMetrics.elapsedMs(openedAt), "phase" to "firstData", "rows" to snapshot.rowCount)
        }
        // Reintento de foco inicial: el de onResume() puede perder la carrera contra el foco por
        // defecto de Android en la botonera si esta acaba su layout después. En cuanto hay datos
        // reales, el Canvas ya está seguro medido/adjunto, así que aquí SIEMPRE gana.
        if (initialCanvasFocusPending && snapshot.rowCount > 0) {
            initialCanvasFocusPending = false
            canvas.post { bindingOrNull?.epgCanvas?.requestFocus() }
        }
    }

    /**
     * Dos estados excluyentes de la pantalla: guía normal (encabezado + botonera + rejilla, grupo
     * [R.id.epgContentGroup]) o estado vacío (solo el mensaje). Vacío = "Todos los canales" ya
     * cargado del todo (sesión arrancada, sin más páginas) y sin ninguna fila. Mientras la primera
     * página aún está cargando, o si la vacía es otra categoría, la guía se pinta como siempre.
     */
    private fun applyEmptyState(snapshot: EpgGuideSnapshot) {
        val b = bindingOrNull ?: return
        val noChannels = snapshot.sessionId > 0 &&
            snapshot.rowCount == 0 &&
            !snapshot.hasMoreChannels &&
            activeCategoryId == TvGuideConstants.ALL_CHANNELS_ID
        if (noChannels) {
            if (b.epgEmptyState.isVisible) return
            // El foco entra en la guía por el Canvas antes de saber que no hay canales. Se pasa al
            // mensaje ANTES de ocultar el Canvas: si no, Android lo mandaría al menú lateral.
            val focusWasInGuide = b.root.hasFocus() || activity?.currentFocus == null
            b.epgEmptyState.visibility = View.VISIBLE
            if (focusWasInGuide) b.epgEmptyState.requestFocus()
            b.epgContentGroup.visibility = View.GONE
        } else {
            if (!b.epgEmptyState.isVisible) return
            val focusWasOnEmptyState = b.epgEmptyState.hasFocus()
            b.epgContentGroup.visibility = View.VISIBLE
            if (focusWasOnEmptyState) b.epgCanvas.requestFocus()
            b.epgEmptyState.visibility = View.GONE
        }
    }

    private fun applyState(state: EpgNavigationState) {
        val canvas = bindingOrNull?.epgCanvas ?: return
        canvas.applyState(state)
        requestLogos(viewModel.snapshots.value)
        requestCatchupFlags(viewModel.snapshots.value)
        renderHeader()
        // El programa seleccionado puede haber cambiado (↑/↓, datos nuevos): el próximo avance del
        // directo se recalcula para caer justo en su final.
        scheduleLiveTick(viewModel.msUntilNextLiveUpdate())
    }

    // ------------------------------------------------------------------ modo directo

    /**
     * Programa el próximo [onLiveTick] (sustituye al pendiente). Solo mientras la guía está en
     * primer plano y en modo directo: explorando (←/→) no hay nada que avanzar -- la línea roja y
     * los colores siguen avanzando por el refresco propio del Canvas.
     */
    private fun scheduleLiveTick(delayMs: Long) {
        val canvas = bindingOrNull?.epgCanvas ?: return
        canvas.removeCallbacks(liveTickRunnable)
        if (!liveTickEnabled || !viewModel.isFollowingLive) return
        canvas.postDelayed(liveTickRunnable, delayMs)
    }

    private fun stopLiveTick() {
        liveTickEnabled = false
        bindingOrNull?.epgCanvas?.removeCallbacks(liveTickRunnable)
    }

    /**
     * Avanza el directo solo cuando es seguro: el mando manda (nada se mueve hasta
     * [LIVE_KEY_QUIET_MS] después de la última tecla, ni con un click de OK aún por resolver), y con
     * un menú o la descripción abiertos (todos son PopupWindow enfocables: la ventana de la guía
     * pierde el foco) tampoco, para no mover la celda a la que están anclados. Si no toca, se
     * reintenta en breve. Nunca toca el foco Android: solo la selección `(fila, instante)`.
     */
    private fun onLiveTick() {
        val canvas = bindingOrNull?.epgCanvas ?: return
        if (!liveTickEnabled || !viewModel.isFollowingLive) return
        val sinceKey = SystemClock.uptimeMillis() - lastGuideKeyAtMs
        val overlayOpen = descriptionPopup?.isShowing == true || !canvas.hasWindowFocus()
        val clickPending = pendingSingleClickRunnable != null || longPressPending
        when {
            sinceKey < LIVE_KEY_QUIET_MS -> scheduleLiveTick(LIVE_KEY_QUIET_MS - sinceKey)
            overlayOpen || clickPending -> scheduleLiveTick(LIVE_RETRY_MS)
            else -> {
                viewModel.followLive() // si cambia el estado, applyState ya lo reprograma
                scheduleLiveTick(viewModel.msUntilNextLiveUpdate())
            }
        }
    }

    /**
     * Panel superior de la referencia: "Canal | Título", metadatos (fecha y hora de inicio,
     * duración, día y horario) y descripción del programa bajo `(fila, instante)`. Solo se
     * actualiza cuando cambia el programa seleccionado (no por cada frame ni por cada scroll).
     */
    private fun renderHeader() {
        val b = bindingOrNull ?: return
        val selection = viewModel.selection
        val program = viewModel.selectedProgram?.takeUnless { it.isGap }
        val programId = program?.id ?: -1L
        val row = selection?.rowIndex ?: -1
        if (programId == headerProgramId && row == headerRow) return
        headerProgramId = programId
        headerRow = row
        val snapshot = viewModel.snapshots.value
        val channelName = if (row in 0 until snapshot.rowCount) snapshot.channelAt(row).name else ""
        if (program == null) {
            b.epgHeaderChannel.text = channelName
            b.epgHeaderChannel.visibility = if (channelName.isBlank()) View.GONE else View.VISIBLE
            b.epgHeaderProgram.text = ""
            // "No hay información..." va en la fila de fecha/hora/duración (petición del usuario:
            // queda mejor ahí que compitiendo con la descripción, que se deja vacía), no bajo el
            // nombre de canal -- ese sigue mostrando solo el nombre.
            b.epgHeaderMeta.text = getString(R.string.epg_no_programs_defined)
            b.epgHeaderDescription.text = ""
            return
        }
        b.epgHeaderChannel.text = channelName
        b.epgHeaderChannel.visibility = if (channelName.isBlank()) View.GONE else View.VISIBLE
        b.epgHeaderProgram.text = styledRun(program.title, R.font.fira_sans_semibold, R.dimen.epg_header_program_title_text_size)
        b.epgHeaderMeta.text = programMeta(program)
        b.epgHeaderDescription.text = program.description.orEmpty()
    }

    /**
     * "Canal • Programa": el separador es un punto medio, no "|" (petición del usuario), y cada
     * mitad lleva su propia fuente/tamaño -- el canal en [R.dimen.epg_header_channel_text_size]/
     * fira_sans_medium, el título del programa más grande, en
     * [R.dimen.epg_header_program_title_text_size]/fira_sans_semibold. `epgHeaderProgram` en el
     * layout ya no fija un tamaño/fuente único que aplique de verdad: con esto spaneado, su
     * `android:fontFamily`/`textSize` quedan como valor de reserva sin efecto visible.
     */
    private fun programTitle(channelName: String, program: EpgProgramItem): CharSequence {
        if (channelName.isBlank()) return styledRun(program.title, R.font.fira_sans_semibold, R.dimen.epg_header_program_title_text_size)
        val channel = SpannableStringBuilder(styledRun(channelName, R.font.fira_sans_medium, R.dimen.epg_header_channel_text_size)).apply {
            setSpan(ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.epg_header_channel_text)), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return SpannableStringBuilder(channel)
            .append(" ") // em space: separa canal y programa sin punto medio
            .append(styledRun(program.title, R.font.fira_sans_semibold, R.dimen.epg_header_program_title_text_size))
    }

    /** Un `CharSequence` con [text] forzado a la fuente [fontRes] y al tamaño [sizeRes] vía spans,
     *  independientemente de lo que el TextView destino tenga puesto por XML. */
    private fun styledRun(text: String, fontRes: Int, sizeRes: Int): CharSequence {
        // Texto vacío (canal aún sin resolver, título vacío): un span EXCLUSIVE_EXCLUSIVE de longitud
        // 0 no se aplica y Android lo registra como error ("cannot have a zero length").
        if (text.isEmpty()) return text
        val typeface = ResourcesCompat.getFont(requireContext(), fontRes) ?: Typeface.DEFAULT
        // Resources.getDimension ya devuelve el valor de un <dimen> en sp resuelto a PÍXELES
        // (aplicando densidad y escala de fuente) -- AbsoluteSizeSpan(px, dip = false) espera
        // exactamente eso, sin ninguna conversión adicional.
        val sizePx = resources.getDimension(sizeRes).toInt()
        return SpannableStringBuilder(text).apply {
            setSpan(TypefaceSpan(typeface), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(AbsoluteSizeSpan(sizePx, false), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** `android.text.style.TypefaceSpan(Typeface)` solo existe desde API 28; este equivalente
     *  mínimo funciona en cualquier versión soportada por la app. */
    private class TypefaceSpan(private val typeface: Typeface) : MetricAffectingSpan() {
        override fun updateDrawState(paint: android.text.TextPaint) { paint.typeface = typeface }
        override fun updateMeasureState(paint: android.text.TextPaint) { paint.typeface = typeface }
    }

    /**
     * "d MMM HH:mm - HH:mm | N min", el mismo formato que el panel superior y el popup de
     * descripción -- fecha/hora en verde (acento de la app), duración en gris/blanco neutro (ver
     * referencia visual del encabezado), en una sola línea. El " | " va literal aquí, no en el
     * recurso de string: un string XML con un espacio inicial (" | %1$d min") lo pierde -- aapt
     * recorta los espacios en los extremos de un string sin comillas -- y el separador desaparecía
     * al concatenar con la fecha/hora.
     */
    private fun programMeta(program: EpgProgramItem): CharSequence {
        val start = Instant.ofEpochMilli(program.startMs).atZone(zone)
        val end = Instant.ofEpochMilli(program.endMs).atZone(zone)
        val minutes = ((program.endMs - program.startMs) / 60_000L).toInt()
        val dayMonth = metaDayFormat.format(start).trimEnd('.')
        val dateTime = "$dayMonth ${metaTimeFormat.format(start)} – ${metaTimeFormat.format(end)}"
        val duration = EpgDurationLabel.short(minutes)
        // Fecha/hora en verde y duración en gris, con el formato corto de las celdas ("1h 50m").
        return SpannableStringBuilder(dateTime).append("  |  ").append(duration).apply {
            val ctx = requireContext()
            setSpan(ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.epg_header_meta_datetime_text)), 0, dateTime.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.epg_header_meta_duration_text)), dateTime.length, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshConfigDependentState()
        // Vuelta a la guía: en directo se pone al día ya; explorando, conserva la posición salvo
        // ausencia larga (ver EpgGuideViewModel.onGuideShown).
        viewModel.onGuideShown()
        categoryAdapter?.setActiveCategory(viewModel.activeCategoryId) // por si la guía cambió al grupo del canal activo
        liveTickEnabled = true
        scheduleLiveTick(viewModel.msUntilNextLiveUpdate())
        // El foco de la app entra en la guía por el Canvas; la selección lógica no depende de él.
        // La primera vez que se abre la guía el Canvas puede no estar aún medido/laid out en este
        // punto del ciclo de vida: requestFocus() no hace nada y Android acaba enfocando por
        // defecto el primer elemento focusable del árbol (la botonera). Un reintento tras el
        // layout (post) cubre ese caso sin tocar nada de la selección lógica.
        val emptyState = bindingOrNull?.epgEmptyState
        if (emptyState != null && emptyState.isVisible) {
            emptyState.requestFocus()
            return
        }
        val canvas = bindingOrNull?.epgCanvas ?: return
        if (!canvas.requestFocus()) {
            canvas.post { bindingOrNull?.epgCanvas?.requestFocus() }
        }
    }

    override fun onPause() {
        stopLiveTick()
        super.onPause()
    }

    override fun onStop() {
        viewModel.onGuideHidden()
        super.onStop()
    }

    // ------------------------------------------------------------------ teclas

    private fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        lastGuideKeyAtMs = SystemClock.uptimeMillis()
        val isGuideKey = keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) return onActivateKey(event)
        if (event.action != KeyEvent.ACTION_DOWN) return isGuideKey
        val handled = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                val move = viewModel.move(EpgDirection.UP)
                // Solo cuando ya no queda fila hacia arriba (primer canal): los selectores superiores.
                if (move == null || move.blocked) focusActiveCategory()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> { viewModel.move(EpgDirection.DOWN); true }
            // ←/→ pasan a modo exploración (lo decide el ViewModel): la guía deja de seguir el reloj.
            KeyEvent.KEYCODE_DPAD_RIGHT -> { viewModel.move(EpgDirection.RIGHT); true }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val move = viewModel.move(EpgDirection.LEFT)
                // Solo cuando ya no queda tiempo hacia atrás: el rail. Si no, ← es navegación de la guía.
                if (move == null || move.blocked) (activity as? TvMainActivity)?.focusRailMenu()
                true
            }
            else -> false
        }
        if (handled) logKey(keyCode)
        return handled
    }

    /**
     * OK/ENTER: pulsación corta activa el programa (reproducir/menú/catch-up, comportamiento de
     * siempre, en el UP); mantenerlo pulsado abre la descripción completa. Temporizador propio
     * armado en el primer DOWN (`repeatCount == 0`) y cancelado en el UP -- más fiable entre
     * mandos que fiarse de `KeyEvent.isLongPress`, que no todos los mandos TV emiten igual.
     */
    private fun onActivateKey(event: KeyEvent): Boolean {
        val canvas = bindingOrNull?.epgCanvas ?: return true
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                longPressPending = true
                canvas.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
            }
            KeyEvent.ACTION_UP -> {
                canvas.removeCallbacks(longPressRunnable)
                if (longPressPending) {
                    longPressPending = false
                    onShortClick(canvas, event.keyCode)
                }
            }
        }
        return true
    }

    /**
     * Un click corto (no mantenido: eso ya lo resuelve [longPressRunnable] por separado) reproduce
     * el canal ([onActivate]); un SEGUNDO click corto dentro de la ventana de doble-click de
     * Android abre el editor de opciones del canal ([EpgChannelOptionsMenu]) en su lugar --
     * "Desactivar editor de opciones del canal" (Reproducción) lo desactiva del todo: con
     * [channelOptionsEditorEnabled] a `false` ni siquiera se espera esa ventana, el click reproduce
     * al instante como antes de que existiera esta función.
     *
     * Con el editor activo, todo click corto queda pendiente ese breve margen (~lo que tarde
     * Android en descartar un doble-click, `ViewConfiguration.getDoubleTapTimeout()`) antes de
     * reproducir de verdad -- coste inherente a distinguir "un click" de "el primero de dos": sin
     * esperar, dos clicks seguidos siempre reproducirían el canal antes de que el segundo llegara a
     * abrir nada.
     */
    private fun onShortClick(canvas: View, keyCode: Int) {
        if (!GuideDoubleClickPolicy.waitsForSecondClick(doubleClickAction)) {
            onActivate()
            logKey(keyCode)
            return
        }
        val pending = pendingSingleClickRunnable
        val now = SystemClock.elapsedRealtime()
        if (pending != null && now - lastShortClickAtMs <= ViewConfiguration.getDoubleTapTimeout()) {
            canvas.removeCallbacks(pending)
            pendingSingleClickRunnable = null
            when (GuideDoubleClickPolicy.decide(doubleClickAction, currentTiming())) {
                GuideDoubleClickPolicy.Outcome.SHOW_CHANNEL_OPTIONS -> showChannelOptionsMenu()
                GuideDoubleClickPolicy.Outcome.SHOW_RECORDING_MENU -> showRecordingMenu()
                GuideDoubleClickPolicy.Outcome.NOTHING -> onActivate()
            }
            logKey(keyCode)
            return
        }
        lastShortClickAtMs = now
        val runnable = Runnable {
            pendingSingleClickRunnable = null
            onActivate()
            logKey(keyCode)
        }
        pendingSingleClickRunnable = runnable
        canvas.postDelayed(runnable, ViewConfiguration.getDoubleTapTimeout().toLong())
    }

    /** Instrumentación temporal (Fase 4, tag EPG4) para las pruebas de dispositivo; se retira en la Fase 5. */
    private fun logKey(keyCode: Int) {
        val s = viewModel.selection ?: return
        val snapshot = viewModel.snapshots.value
        val state = viewModel.state.value
        EpgMetrics.log(
            "EPG4", null, "phase" to "key", "key" to KeyEvent.keyCodeToString(keyCode),
            "row" to s.rowIndex, "channel" to (if (s.rowIndex in 0 until snapshot.rowCount) snapshot.channelAt(s.rowIndex).name else null),
            "instant" to s.instantMs, "program" to viewModel.selectedProgram?.title,
            "scrollX" to state?.viewport?.scrollXPx, "scrollY" to state?.viewport?.scrollYPx,
            "drawMs" to (bindingOrNull?.epgCanvas?.stats?.drawNanos ?: 0L) / 1_000_000.0,
            "rowsMs" to (bindingOrNull?.epgCanvas?.stats?.rowsNanos ?: 0L) / 1_000_000.0,
            "programs" to bindingOrNull?.epgCanvas?.stats?.programsDrawn
        )
    }

    /**
     * ATRÁS (solución B, 2026-12-05; la decisión vive en [EpgBackPolicy], con pruebas):
     *  0. Popup de descripción completa abierto: lo cierra, nada más. (El panel "Programar
     *     grabación" es un PopupWindow con ventana propia: mientras está abierto, este Fragment y
     *     TvMainActivity no reciben BACK; lo resuelve `EpgScheduleRecordingMenu` vía
     *     `EpgPopupRootLayout`, y al cerrarse esta política vuelve a regir sola.)
     *  1. Foco en el Canvas y modo exploración (se usó ←/→, ver
     *     [EpgGuideViewModel.isFollowingLive]): vuelve al directo -- MISMO canal/fila, solo se
     *     corrige el tiempo -- y el foco se queda en el Canvas.
     *  2. Foco en el Canvas y modo directo: sube el foco a la botonera, sobre la categoría ACTIVA
     *     (desplazándola a la vista si está lejos). NUNCA cambia de categoría.
     *  3. Foco en la botonera: la guía no consume ATRÁS y TvMainActivity enfoca el rail/abre el
     *     menú -- mismo patrón que TvOptionsFragment.isFocusInContent().
     */
    override fun canHandleBack(): Boolean = EpgBackPolicy.consumes(currentBackAction())

    override fun handleBack(): Boolean {
        val action = currentBackAction()
        when (action) {
            EpgBackPolicy.Action.DISMISS_POPUP -> descriptionPopup?.dismiss()
            EpgBackPolicy.Action.JUMP_TO_NOW -> viewModel.jumpToNow()
            EpgBackPolicy.Action.FOCUS_CATEGORIES -> focusActiveCategory()
            EpgBackPolicy.Action.LET_MENU -> Unit
        }
        return EpgBackPolicy.consumes(action)
    }

    private fun currentBackAction(): EpgBackPolicy.Action = EpgBackPolicy.decide(
        popupOpen = descriptionPopup?.isShowing == true,
        focusInCanvas = isFocusInCanvas(),
        followingLive = viewModel.isFollowingLive
    )

    private fun isFocusInCanvas(): Boolean = activity?.currentFocus === bindingOrNull?.epgCanvas

    /** Sube el foco a la botonera, sobre la pill de la categoría activa (la desplaza a la vista si hace falta). */
    private fun focusActiveCategory() {
        val list = bindingOrNull?.epgCategoryList ?: return
        val index = EpgBackPolicy.categoryIndexToFocus(categoryAdapter?.categoryIds().orEmpty(), activeCategoryId)
        list.scrollToPosition(index)
        list.post {
            val view = bindingOrNull?.epgCategoryList?.layoutManager?.findViewByPosition(index)
            if (view != null) view.requestFocus() else bindingOrNull?.epgCategoryList?.requestFocus()
        }
    }

    // ------------------------------------------------------------------ botonera de categorías
    //
    // Único selector superior (se eliminó el de día: Ayer/Hoy/Mañana). Una pill siempre visible por
    // categoría, recortada al borde de la pantalla y navegable/desplazable con D-pad
    // ([EpgCategoryAdapter] + `LinearLayoutManager` horizontal, que resuelven de serie el foco
    // izquierda/derecha entre pills y el auto-scroll para mantener visible la enfocada).

    private fun setUpCategoryList() {
        val list = binding.epgCategoryList
        list.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        val adapter = EpgCategoryAdapter(onSelected = { category -> onCategorySelected(category) })
        categoryAdapter = adapter
        list.adapter = adapter
        // "Todos los canales" ya mismo (igual de rápido que la propia rejilla); el resto de
        // categorías en cuanto resuelva loadStructure() en segundo plano (TvGuideRepository ya
        // colapsa esa consulta a una por lista, no una por categoría, y las listas se resuelven en
        // paralelo entre sí -- ver comentarios en TvGuideRepository.buildStructureInternal).
        // La pill marcada es la categoría que la guía está MOSTRANDO (la del ViewModel, que
        // sobrevive a salir y volver), no "Todos los canales" por defecto: al volver a la guía con
        // Deportes cargado, el menú debe decir Deportes.
        adapter.setActiveCategory(activeCategoryId)
        adapter.submit(listOf(allChannelsCategory()), showPlaylistLabels = false, playlistNames = emptyMap())
        viewLifecycleOwner.lifecycleScope.launch {
            val structure = runCatching { requireAppContainer().tvGuideRepository.loadStructure() }.getOrNull() ?: return@launch
            val list = bindingOrNull?.epgCategoryList ?: return@launch
            adapter.submit(structure.categories, structure.showPlaylistLabels, structure.playlistNames)
            // Y que se vea: si la activa queda fuera de pantalla (categoría lejana), la botonera se
            // desplaza hasta ella. Si esa categoría ya no existe (lista borrada o cambiada mientras
            // se estaba fuera), se vuelve a "Todos los canales" en vez de dejar la guía mostrando
            // una categoría que el menú no puede marcar.
            val activeIndex = structure.categories.indexOfFirst { it.id == activeCategoryId }
            when {
                activeIndex > 0 -> list.scrollToPosition(activeIndex)
                activeIndex < 0 && activeCategoryId != TvGuideConstants.ALL_CHANNELS_ID ->
                    structure.categories.firstOrNull { it.id == TvGuideConstants.ALL_CHANNELS_ID }
                        ?.let(::onCategorySelected)
            }
        }
    }

    private fun onCategorySelected(category: TvGuideCategory) {
        if (!viewModel.selectCategory(category.id)) return
        categoryAdapter?.setActiveCategory(category.id)
    }

    private fun allChannelsCategory() = TvGuideCategory(
        id = TvGuideConstants.ALL_CHANNELS_ID,
        name = "",
        sourceCategoryId = TvGuideConstants.ALL_CHANNELS_ID,
        playlistId = null
    )

    // ------------------------------------------------------------------ reproducción (infraestructura existente)

    /** OK: activa el programa real bajo `(fila, instante)`; en un hueco (canal sin datos), reproduce igualmente el canal en directo. */
    private fun onActivate() {
        val program = viewModel.activate() // dispara onProgramActivated si hay programa real; no toca EpgNavigationController
        if (program != null) return
        val row = viewModel.selection?.rowIndex ?: return
        val source = viewModel.sourceChannelAt(row) ?: return
        playChannelWithoutProgram(source)
    }

    /**
     * Reparte por tiempo, igual que la versión móvil de la guía: futuro → menú de acciones
     * (Recordar/Grabar/Programar grabación/Añadir a mi lista); ya emitido → catch-up si el canal
     * lo tiene; en emisión → directo, como siempre.
     */
    private fun onProgramActivated(program: EpgProgramItem, source: EpgSourceChannel) {
        val now = System.currentTimeMillis()
        when {
            program.startMs > now -> showProgramActionsMenu(program, source)
            program.endMs <= now -> playPastProgramIfCatchup(source, program)
            else -> play(source, program)
        }
    }

    /** Programa EN EMISIÓN: sintoniza el canal en directo (PlaybackLauncher → ParentalControlGate → PlayerActivity). */
    private fun play(source: EpgSourceChannel, program: EpgProgramItem) {
        val now = System.currentTimeMillis()
        val current = if (program.range.contains(now)) TvProgram(program.title, program.description, program.startMs, program.endMs) else null
        EpgMetrics.log("EPG4", null, "phase" to "playLive", "channel" to source.name, "program" to program.title)
        launchLiveChannel(source, current)
    }

    /** Canal sin programa bajo el cursor (hueco/"Sin información"): reproduce igualmente el canal en directo. */
    private fun playChannelWithoutProgram(source: EpgSourceChannel) {
        EpgMetrics.log("EPG4", null, "phase" to "playLive", "channel" to source.name, "program" to null)
        launchLiveChannel(source, current = null)
    }

    private fun launchLiveChannel(source: EpgSourceChannel, current: TvProgram?) {
        viewLifecycleOwner.lifecycleScope.launch {
            val channel = bridge.playerChannel(source, current)
            if (channel == null) {
                EpgMetrics.log("EPG4", null, "phase" to "activateIgnored", "reason" to "sin url", "channel" to source.name)
                return@launch
            }
            val activity = activity ?: return@launch
            PlaybackLauncher.launchLive(context = activity, url = channel.streamUrl, title = channel.title, channel = channel) {
                PlayerIntent.fromChannel(
                    context = activity,
                    channel = channel,
                    channels = listOf(channel),
                    isLive = true,
                    zapScope = ZapChannelScope.ALL_CHANNELS,
                    guideCategoryId = activeCategoryId
                )
            }
        }
    }

    /** Programa YA EMITIDO: si el canal tiene catch-up y el programa sigue dentro de la ventana de archivo, lo reproduce (mismo mecanismo que móvil, `CatchupPlaybackLauncher`); si no, sin acción. */
    private fun playPastProgramIfCatchup(source: EpgSourceChannel, program: EpgProgramItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            val channel = runCatching { bridge.tvChannel(source) }.getOrNull()
            if (channel == null) {
                EpgMetrics.log("EPG4", null, "phase" to "activateIgnored", "reason" to "canal no resuelto", "channel" to source.name)
                notifyCatchupUnavailable()
                return@launch
            }
            if (!channel.hasCatchup) {
                EpgMetrics.log("EPG4", null, "phase" to "activateIgnored", "reason" to "programa pasado sin catchup", "channel" to source.name)
                notifyCatchupUnavailable()
                return@launch
            }
            val tvProgram = TvProgram(program.title, program.description, program.startMs, program.endMs)
            if (!CatchupArchiveWindow.isProgramInArchive(tvProgram, channel.catchupArchiveStartMs)) {
                EpgMetrics.log("EPG4", null, "phase" to "activateIgnored", "reason" to "fuera de ventana de catchup", "channel" to source.name)
                notifyCatchupUnavailable()
                return@launch
            }
            val activity = activity ?: return@launch
            EpgMetrics.log("EPG4", null, "phase" to "playCatchup", "channel" to source.name, "program" to program.title)
            CatchupPlaybackLauncher.launch(activity, channel, tvProgram)
        }
    }

    private fun notifyCatchupUnavailable() {
        val context = context ?: return
        Toast.makeText(context, R.string.epg_catchup_not_available, Toast.LENGTH_SHORT).show()
    }

    /** Programa FUTURO: mismas 4 opciones que la versión móvil, en un popup anclado sobre la celda. */
    private fun showProgramActionsMenu(
        program: EpgProgramItem,
        source: EpgSourceChannel,
        recordingOnly: Boolean = false
    ) {
        val canvas = bindingOrNull?.epgCanvas ?: return
        val rect = canvas.selectedProgramScreenRect() ?: return
        val activity = activity ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val channel = runCatching { bridge.tvChannel(source) }.getOrNull() ?: return@launch
            val tvProgram = TvProgram(program.title, program.description, program.startMs, program.endMs)
            EpgProgramActionsMenu.show(
                activity = activity,
                lifecycleOwner = viewLifecycleOwner,
                anchor = canvas,
                anchorRect = rect,
                channel = channel,
                program = tvProgram,
                container = requireAppContainer(),
                recordingOnly = recordingOnly
            )
        }
    }

    private fun currentTiming(): GuideDoubleClickPolicy.Timing {
        val program = viewModel.selectedProgram?.takeUnless { it.isGap }
            ?: return GuideDoubleClickPolicy.Timing.GAP
        val now = System.currentTimeMillis()
        return when {
            program.startMs > now -> GuideDoubleClickPolicy.Timing.FUTURE
            program.endMs <= now -> GuideDoubleClickPolicy.Timing.PAST
            else -> GuideDoubleClickPolicy.Timing.LIVE
        }
    }

    /** Doble OK con "Menú de grabación": el menú de programas, solo con las dos grabaciones. */
    private fun showRecordingMenu() {
        val program = viewModel.selectedProgram?.takeUnless { it.isGap } ?: return
        val row = viewModel.selection?.rowIndex ?: return
        val source = viewModel.sourceChannelAt(row) ?: return
        showProgramActionsMenu(program, source, recordingOnly = true)
    }

    /**
     * Doble click en OK/ENTER sobre CUALQUIER programa (en emisión, pasado o futuro; huecos
     * incluidos, ver [onShortClick]): abre el editor de opciones del canal bajo el cursor, mismas 4
     * opciones que el diálogo de móvil ([com.trama.trama.ui.channel.ChannelOptionsDialog]). No
     * llega aquí si "Desactivar editor de opciones del canal" está activo -- ver
     * [channelOptionsEditorEnabled].
     */
    private fun showChannelOptionsMenu() {
        val canvas = bindingOrNull?.epgCanvas ?: return
        val row = viewModel.selection?.rowIndex ?: return
        val source = viewModel.sourceChannelAt(row) ?: return
        val rect = canvas.selectedProgramScreenRect() ?: return
        val activity = activity ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val channel = runCatching { bridge.tvChannel(source) }.getOrNull() ?: return@launch
            // A diferencia de móvil (TvFragment.onChannelOptionsLongPress → viewModel.refreshChannelEpg),
            // la sesión de la guía cachea el offset de cada fila una sola vez al paginarla
            // (EpgGuideSession.Row.offsetMs); no hay un "refrescar esta fila" barato desde aquí sin
            // reconstruir la sesión entera, así que el nuevo desfase se aplica la próxima vez que
            // este canal se cargue (reabrir la guía, cambiar de categoría y volver...), no al
            // instante.
            EpgChannelOptionsMenu.show(
                activity = activity,
                anchor = canvas,
                anchorRect = rect,
                channel = channel,
                store = requireAppContainer().channelOptionsStore
            )
        }
    }

    /**
     * Mantener pulsado OK/ENTER: descripción completa del programa seleccionado (cualquiera,
     * pasado/actual/futuro), en un panel con velo oscuro anclado a la esquina superior derecha,
     * con scroll si no cabe entera. Sin efecto sobre huecos "Sin información" (nada que describir).
     */
    private fun showProgramDescription() {
        val canvas = bindingOrNull?.epgCanvas ?: return
        val activity = activity ?: return
        val program = viewModel.selectedProgram?.takeUnless { it.isGap } ?: return
        val row = viewModel.selection?.rowIndex ?: return
        val snapshot = viewModel.snapshots.value
        val channelName = if (row in 0 until snapshot.rowCount) snapshot.channelAt(row).name else ""
        val description = program.description?.takeIf { it.isNotBlank() } ?: getString(R.string.tv_no_description)
        descriptionPopup = EpgProgramDescriptionPopup.show(
            activity = activity,
            anchor = canvas,
            title = programTitle(channelName, program).toString(),
            meta = programMeta(program).toString(),
            description = description
        )
    }

    // ------------------------------------------------------------------ logos (fuera de onDraw)

    /** Pide a Glide los logos de las filas visibles (± margen) que aún no están en la caché. */
    private fun requestLogos(snapshot: EpgGuideSnapshot) {
        val canvas = bindingOrNull?.epgCanvas ?: return
        val rows = canvas.visibleRows()
        if (rows.isEmpty()) return
        val first = (rows.first - LOGO_PREFETCH_ROWS).coerceAtLeast(0)
        val last = (rows.last + LOGO_PREFETCH_ROWS).coerceAtMost(snapshot.rowCount - 1)
        val size = (viewModel.config.channelCellSizePx - 2 * viewModel.config.channelLogoPaddingPx).coerceAtLeast(8)
        for (i in first..last) {
            val url = snapshot.channelAt(i).logoUrl ?: continue
            if (!viewModel.logoCache.shouldRequest(url)) continue
            Glide.with(this)
                .asBitmap()
                .load(url)
                .override(size * 2, size * 2)
                .fitCenter()
                .into(object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                        // La caché guarda una COPIA propia, nunca el bitmap de Glide. `resource`
                        // pertenece a Glide: en cuanto este fragment se destruye (cambio de
                        // sección) Glide lo da por liberado y REUTILIZA su memoria para decodificar
                        // otras imágenes, pero [EpgLogoCache] vive en un ViewModel de la Activity y
                        // seguía pintando ese mismo objeto -- al volver a la guía y navegar, los
                        // logos aparecían intercambiados entre canales (cada decodificación nueva
                        // pisaba uno ya cacheado bajo otra URL). Con la copia, el ciclo de vida de
                        // Glide ya no puede tocar lo que pinta el Canvas.
                        val owned = runCatching { resource.copy(ownedLogoConfig(resource), false) }.getOrNull()
                        if (owned == null) {
                            // Problema puntual de memoria, no un logo inexistente: se podrá volver a pedir.
                            viewModel.logoCache.release(url)
                            return
                        }
                        viewModel.logoCache.put(url, owned)
                        bindingOrNull?.epgCanvas?.invalidate()
                    }
                    override fun onLoadFailed(errorDrawable: Drawable?) { viewModel.logoCache.markFailed(url) }
                    // Cancelada (p. ej. se sale de la guía con la carga a medias): sin esto la URL
                    // se quedaba "en vuelo" para siempre y no se volvía a pedir en toda la sesión.
                    override fun onLoadCleared(placeholder: Drawable?) { viewModel.logoCache.release(url) }
                })
        }
    }

    /** Config de la copia propia de un logo: la del original, salvo HARDWARE (o desconocida), que
     * se pasa a ARGB_8888 -- un bitmap HARDWARE no es copiable a sí mismo de forma portable. */
    private fun ownedLogoConfig(source: Bitmap): Bitmap.Config {
        val config = source.config
        return if (config == null || config == Bitmap.Config.HARDWARE) Bitmap.Config.ARGB_8888 else config
    }

    // ------------------------------------------------------------------ catchup (fuera de onDraw)

    /** Resuelve, para las filas visibles (± margen) aún no consultadas, si el canal tiene catchup. */
    private fun requestCatchupFlags(snapshot: EpgGuideSnapshot) {
        val canvas = bindingOrNull?.epgCanvas ?: return
        val rows = canvas.visibleRows()
        if (rows.isEmpty()) return
        val first = (rows.first - LOGO_PREFETCH_ROWS).coerceAtLeast(0)
        val last = (rows.last + LOGO_PREFETCH_ROWS).coerceAtMost(snapshot.rowCount - 1)
        for (i in first..last) {
            val channelId = snapshot.channelAt(i).id
            if (!catchupRequested.add(channelId)) continue
            val source = viewModel.sourceChannelAt(i) ?: continue
            viewLifecycleOwner.lifecycleScope.launch {
                val hasCatchup = runCatching { bridge.tvChannel(source).hasCatchup }.getOrDefault(false)
                if (hasCatchup) {
                    catchupCache[channelId] = true
                    bindingOrNull?.epgCanvas?.invalidate()
                }
            }
        }
    }

    private companion object {
        const val LOGO_PREFETCH_ROWS = 6
        /** Quietud del mando exigida antes de que el directo mueva la selección. */
        const val LIVE_KEY_QUIET_MS = 2_000L
        /** Reintento del avance del directo mientras hay un menú/descripción abiertos. */
        const val LIVE_RETRY_MS = 1_000L
    }
}
