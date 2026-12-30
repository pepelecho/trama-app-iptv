package com.trama.trama.ui.androidtv.menu

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Typeface
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import com.trama.trama.R
import com.trama.trama.databinding.FragmentTvMenuBinding
import com.trama.trama.ui.androidtv.navigation.TvMenuDestination

/**
 * Foco y estado de selección del rail vertical TV. `UP`/`DOWN` mueven entre ítems del rail;
 * `RIGHT` entra al contenido; `LEFT` no hace nada (el rail es el borde izquierdo de la UI).
 *
 * El rail también alterna entre colapsado (solo iconos) y expandido (iconos + etiqueta, con un
 * degradado de fondo) según si algún ítem del rail tiene el foco — el contenedor siempre mide
 * el ancho expandido (ver `activity_tv_main.xml`), así que expandir/colapsar es solo mostrar u
 * ocultar la etiqueta de cada ítem (índice 1 dentro de su `LinearLayout`), nunca mueve el icono.
 */
class TvMenuHandler(
    private val binding: FragmentTvMenuBinding,
    private val onMenuSelected: (TvMenuDestination) -> Unit,
    private val onNavigateRightToContent: () -> Unit,
    /** Se invoca cuando cambia el estado expandido/colapsado del rail (mismo criterio que el
     *  fondo del rail y las etiquetas). Por defecto no-op. */
    private val onExpandedChanged: (Boolean) -> Unit = {},
    /** Opacidad 0..1 del fondo del menú (scrim + cristal). Vale 1 al abrir (instantáneo). Al
     *  cerrar, el fondo desaparece de golpe salvo la zona del logo ([logoOnly] = true), que baja
     *  poco a poco para que el logo no pise el texto mientras se borra. Se llama en cada
     *  fotograma del fundido. */
    private val onBackdropAlpha: (alpha: Float, logoOnly: Boolean) -> Unit = { _, _ -> }
) {

    private val railOrder: List<Pair<TvMenuDestination, ViewGroup>> = with(binding) {
        listOf(
            TvMenuDestination.SEARCH to tvMenuSearch,
            TvMenuDestination.HOME to tvMenuHome,
            TvMenuDestination.TV to tvMenuTv,
            TvMenuDestination.MOVIES to tvMenuMovies,
            TvMenuDestination.SERIES to tvMenuSeries,
            TvMenuDestination.SPORTS to tvMenuSports,
            TvMenuDestination.RECORDINGS to tvMenuRecordings,
            TvMenuDestination.MY_LIST to tvMenuMyList,
            TvMenuDestination.SETTINGS to tvMenuSettings
        )
    }

    private val viewsByDestination: Map<TvMenuDestination, ViewGroup> = railOrder.toMap()

    private var selectedDestination: TvMenuDestination = TvMenuDestination.HOME

    private val regularFont: Typeface? = ResourcesCompat.getFont(binding.root.context, R.font.fira_sans_regular)
    private val mediumFont: Typeface? = ResourcesCompat.getFont(binding.root.context, R.font.fira_sans_medium)

    init {
        setupListeners()
        selectMenu(TvMenuDestination.HOME)
        updateExpandedState()
    }

    private fun setupListeners() {
        railOrder.forEachIndexed { index, (destination, view) ->
            // Evita que el focus-finder "escape" del rail hacia el contenido u otras direcciones.
            view.nextFocusLeftId = view.id
            // Orden explícito: con el hueco antes de Opciones, el buscador de foco por cercanía
            // saltaba desde «Mi lista» a las tarjetas «Más» de Deportes.
            view.nextFocusUpId = railOrder.getOrElse(index - 1) { destination to view }.second.id
            view.nextFocusDownId = railOrder.getOrElse(index + 1) { destination to view }.second.id

            view.setOnClickListener {
                selectMenu(destination)
                onMenuSelected(destination)
            }
            view.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        onNavigateRightToContent()
                        true
                    }
                    // El menú es el borde izquierdo: LEFT no debe caer al siguiente ítem (DOWN).
                    KeyEvent.KEYCODE_DPAD_LEFT -> true
                    KeyEvent.KEYCODE_DPAD_UP -> index == 0
                    KeyEvent.KEYCODE_DPAD_DOWN -> index == railOrder.lastIndex
                    else -> false
                }
            }
            // Se pospone a la siguiente pasada: cuando el foco pasa de un ítem del rail a otro,
            // el que lo pierde dispara este callback antes de que el que lo gana lo reciba —
            // comprobar isMenuFocused() de inmediato daría un falso "nada enfocado" a mitad de
            // ese tránsito.
            view.setOnFocusChangeListener { v, _ -> v.post { updateExpandedState() } }
        }
    }

    fun selectMenu(destination: TvMenuDestination) {
        selectedDestination = destination
        viewsByDestination.forEach { (dest, view) ->
            view.isSelected = dest == destination
            // Letra fina en reposo y de peso medio solo en la página actual (jerarquía sin color).
            (view.getChildAt(2) as? TextView)?.typeface = if (dest == destination) mediumFont else regularFont
        }
    }

    fun focusSelectedItem() {
        viewsByDestination[selectedDestination]?.requestFocus()
    }

    fun isMenuFocused(): Boolean = viewsByDestination.values.any(View::isFocused)

    /**
     * Mientras un overlay a pantalla completa (p. ej. editor de listas) está abierto, el rail
     * no debe participar en la navegación D-pad ni robar el foco.
     */
    fun setFocusParticipationEnabled(enabled: Boolean) {
        binding.root.descendantFocusability = if (enabled) {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        } else {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        railOrder.forEach { (_, view) ->
            view.isFocusable = enabled
            view.isFocusableInTouchMode = enabled
            view.isClickable = enabled
            if (!enabled && view.isFocused) view.clearFocus()
        }
        if (!enabled) updateExpandedState()
    }

    /**
     * Fuerza el rail colapsado (sin foco en ítems). El expandido depende del foco y no debe
     * sobrevivir a un paso por segundo plano.
     */
    fun collapseForBackground() {
        viewsByDestination.values.forEach { view ->
            if (view.isFocused) view.clearFocus()
        }
        updateExpandedState()
    }

    private var backdropExpanded: Boolean? = null
    private var fadeAnimator: ValueAnimator? = null
    private var backdropAlpha = 0f

    private fun updateExpandedState() {
        val expanded = isMenuFocused()
        // Etiquetas: siempre al instante (como antes); solo el fondo se desvanece al cerrar.
        railOrder.forEach { (_, item) ->
            // Índice 1 = separador, índice 2 = etiqueta — ambos visibles en cualquier ítem
            // mientras el rail esté expandido, sin depender de foco/selección.
            item.getChildAt(1)?.isVisible = expanded
            item.getChildAt(2)?.isVisible = expanded
        }
        if (expanded == backdropExpanded) return
        val first = backdropExpanded == null
        backdropExpanded = expanded
        fadeAnimator?.cancel()
        fadeAnimator = null
        // Opción B: un mismo fundido corto al abrir y al cerrar, igual en todas las pantallas
        // (Inicio incluido). La animación parte del valor actual, así que abrir y cerrar rápido
        // no provoca saltos.
        val target = if (expanded) 1f else 0f
        // Al abrir, el fondo entra al instante: las etiquetas del menú también, y si el cristal
        // llegara después se vería el texto nítido de debajo solapado con ellas.
        if (first || expanded || !binding.root.isAttachedToWindow) {
            backdropAlpha = target
            applyBackdrop(target, logoOnly = false)
        } else {
            fadeAnimator = ValueAnimator.ofFloat(backdropAlpha, target).apply {
                duration = BACKDROP_FADE_OUT_MS
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    backdropAlpha = it.animatedValue as Float
                    applyBackdrop(backdropAlpha, logoOnly = false)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (fadeAnimator === animation) fadeAnimator = null
                    }
                })
                start()
            }
        }
        onExpandedChanged(expanded)
    }

    private var scrimMode = 0 // 0 = barra sin fondo, 1 = scrim completo, 2 = solo zona del logo

    private fun applyBackdrop(alpha: Float, logoOnly: Boolean) {
        if (alpha > 0.001f) {
            val mode = if (logoOnly) 2 else 1
            if (scrimMode != mode) {
                if (logoOnly) {
                    val density = binding.root.resources.displayMetrics.density
                    val scrim = androidx.core.content.ContextCompat.getDrawable(
                        binding.root.context, R.drawable.gradient_tv_rail_expanded
                    )!!.mutate()
                    binding.root.background = TvMenuFeatherTopDrawable(
                        scrim,
                        TvMenuBackdropBlur.LOGO_ZONE_PLATEAU_DP * density,
                        TvMenuBackdropBlur.LOGO_ZONE_FADE_DP * density
                    )
                } else {
                    binding.root.setBackgroundResource(R.drawable.gradient_tv_rail_expanded)
                }
                scrimMode = mode
            }
            binding.root.background?.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        } else if (scrimMode != 0 || backdropExpanded != true) {
            binding.root.setBackgroundResource(R.drawable.bg_tv_rail_bar)
            scrimMode = 0
        }
        onBackdropAlpha(alpha, logoOnly)
    }

    private companion object {
        /** Al cerrar tarda un poco más: así el logo que se borra no se junta con el texto sin difuminado. */
        const val BACKDROP_FADE_OUT_MS = 300L
        /** Pantallas con títulos o letras bajo la zona del logo: ahí el fondo evita que el logo pise el texto. */
        val SCREENS_WITH_TEXT = setOf(
            TvMenuDestination.SEARCH, TvMenuDestination.TV, TvMenuDestination.MOVIES,
            TvMenuDestination.SERIES, TvMenuDestination.SPORTS, TvMenuDestination.RECORDINGS,
            TvMenuDestination.MY_LIST, TvMenuDestination.SETTINGS
        )
    }
}
