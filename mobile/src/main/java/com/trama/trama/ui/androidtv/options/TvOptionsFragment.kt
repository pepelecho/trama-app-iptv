package com.trama.trama.ui.androidtv.options

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.children
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.trama.trama.R
import com.trama.trama.databinding.FragmentTvOptionsBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.settings.SettingsHost
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.playlist.wizard.PlaylistWizardFragment

/**
 * Opciones TV v2 — shell activo (única implementación de Opciones TV).
 * Todas las secciones con contenido real (ver [TvOptionsSection]).
 */
class TvOptionsFragment :
    BaseFragment<FragmentTvOptionsBinding>(FragmentTvOptionsBinding::inflate),
    BackNavigationConsumer,
    SettingsHost {

    private enum class OverlayMode { NONE, ADD_WIZARD, EDITOR }

    private val sectionViews = linkedMapOf<TvOptionsSection, TextView>()
    private var currentSection: TvOptionsSection = TvOptionsSection.GENERAL
    private lateinit var generalSection: TvOptionsGeneralSection
    private lateinit var listsSection: TvOptionsListsSection
    private lateinit var playbackSection: TvOptionsPlaybackSection
    private lateinit var sportsSection: TvOptionsSportsSection
    private lateinit var parentalSection: TvOptionsParentalSection
    private lateinit var otherSection: TvOptionsOtherSection
    private lateinit var legalSection: TvOptionsLegalSection
    private var overlayMode = OverlayMode.NONE
    /** Última lista abierta en el editor: al cerrar el overlay devolvemos el foco a su fila. */
    private var lastEditedPlaylistId: Long = 0L

    /** El usuario pulsó → hacia un contenido que aún no tenía filas: entrar en cuanto lleguen. Ver
     *  [onSectionRowsChanged]. */
    private var enterContentWhenReady = false

    /** El foco está en la columna de secciones porque el usuario lo llevó ahí (no porque se cayera
     *  al reconstruirse el contenido). Ver [trackRailFocusOrigin]. */
    private var railFocusByUser = false

    override fun initComponents() {
        // Sin launchers SAF: en TV el respaldo, la restauración y la carpeta de grabación usan el
        // navegador de archivos propio sobre el almacenamiento del dispositivo (LocalStorageAccess).
        generalSection = TvOptionsGeneralSection(host = this)
        listsSection = TvOptionsListsSection(
            host = this,
            onOpenAdd = { openAddPlaylistWizard() },
            onOpenEditor = { openPlaylistEditor(it) },
            onRowsChanged = { memo, policy ->
                onSectionRowsChanged(TvOptionsSection.LISTS, memo, policy)
            }
        )
        playbackSection = TvOptionsPlaybackSection(
            host = this,
            onRowsChanged = { memo, policy ->
                onSectionRowsChanged(TvOptionsSection.PLAYBACK, memo, policy)
            }
        )
        sportsSection = TvOptionsSportsSection(
            host = this,
            onRowsChanged = { memo, policy ->
                onSectionRowsChanged(TvOptionsSection.SPORTS, memo, policy)
            },
            onTitleChange = { title, showBack ->
                if (currentSection == TvOptionsSection.SPORTS && overlayMode == OverlayMode.NONE) {
                    binding.tvOptionsContentTitle.text = title
                    binding.tvOptionsContentBack.isVisible = showBack
                }
            }
        )
        parentalSection = TvOptionsParentalSection(
            host = this,
            onRowsChanged = { memo, policy ->
                onSectionRowsChanged(TvOptionsSection.PARENTAL, memo, policy)
            },
            onTitleChange = { title, showBack ->
                if (currentSection == TvOptionsSection.PARENTAL && overlayMode == OverlayMode.NONE) {
                    binding.tvOptionsContentTitle.text = title
                    binding.tvOptionsContentBack.isVisible = showBack
                }
            }
        )
        otherSection = TvOptionsOtherSection(
            host = this,
            onRowsChanged = { memo, policy ->
                onSectionRowsChanged(TvOptionsSection.OTHER, memo, policy)
            }
        )
        legalSection = TvOptionsLegalSection(host = this)
        childFragmentManager.addOnBackStackChangedListener {
            if (overlayMode != OverlayMode.NONE && childFragmentManager.backStackEntryCount == 0) {
                hideOverlayUi()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Conceder (o no) "Mostrar sobre otras apps" pasa por una Activity de ajustes del sistema
        // fuera de Trama, así que no hay ningún callback al volver -- solo este onResume. Sin
        // refrescar aquí, la fila de arranque automático podía seguir mostrando su descripción
        // normal aunque el usuario hubiera vuelto de esa pantalla sin conceder nada de verdad.
        if (currentSection == TvOptionsSection.GENERAL && ::generalSection.isInitialized) {
            generalSection.refreshPermissionSubtitles()
        }
        if (currentSection == TvOptionsSection.OTHER && ::otherSection.isInitialized) {
            otherSection.refreshPermissionState()
        }
    }

    override fun initUi() {
        binding.tvOptionsOverlayBack.setOnClickListener { handleOverlayBack() }
        binding.tvOptionsOverlayBack.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    handleOverlayBack()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    // El breadcrumb "‹" es enfocable y ABAJO entra al formulario visible (editor o
                    // hijo categorías/EPG): nunca se queda atrapado en la cabecera del overlay.
                    TvOptionsFocus.firstFocusableChild(binding.overlayContainer)?.requestFocus()
                    true
                }
                else -> false
            }
        }
        wireContentBack()
        binding.tvOptionsContentScroll.viewTreeObserver.addOnGlobalFocusChangeListener(revealTopOnFirstRow)
        buildSectionRail()
        selectSection(TvOptionsSection.GENERAL, focusContent = false)
        binding.tvOptionsSectionRail.post {
            sectionViews[TvOptionsSection.GENERAL]?.requestFocus()
        }
    }

    override fun initListeners() = Unit

    /**
     * Al subir con el mando hasta la PRIMERA fila enfocable de una sección, el contenido vuelve
     * arriba del todo. Por encima de esa fila suele haber cosas que no reciben foco (cabecera del
     * bloque, nota aclaratoria): el desplazamiento automático de Android solo mueve lo justo para
     * que se vea la fila enfocada, así que se quedaban cortadas fuera de pantalla y no había forma
     * de volver a verlas sin salir y entrar en la sección ("Otros" perdía "Grabación" y su nota).
     * Va con post: después del desplazamiento que el propio NestedScrollView hace al cambiar el foco.
     */
    private val revealTopOnFirstRow = ViewTreeObserver.OnGlobalFocusChangeListener { oldFocus, newFocus ->
        val b = bindingOrNull ?: return@OnGlobalFocusChangeListener
        if (newFocus == null || overlayMode != OverlayMode.NONE) return@OnGlobalFocusChangeListener
        trackRailFocusOrigin(b, oldFocus, newFocus)
        val first = TvOptionsFocus.firstFocusableChild(b.tvOptionsContentRows)
            ?: return@OnGlobalFocusChangeListener
        if (newFocus !== first) return@OnGlobalFocusChangeListener
        b.tvOptionsContentScroll.post { bindingOrNull?.tvOptionsContentScroll?.smoothScrollTo(0, 0) }
    }

    /**
     * Mantiene [railFocusByUser]: ¿el foco está en la columna de secciones porque el USUARIO lo
     * llevó ahí, o porque se cayó ahí solo?
     *
     * Cuando una sección reconstruye sus filas (Deportes lo hace con cada cambio y cada subpantalla),
     * `removeAllViews()` borra la fila enfocada y Android deja caer el foco en lo primero enfocable
     * que encuentra: la columna de secciones. La sección avisa acto seguido con ENTER para recuperar
     * el foco en el contenido. [onSectionRowsChanged] degrada ese ENTER a REFRESH cuando el usuario
     * está en la columna (para que OK sobre una sección no meta el foco en su primera fila)... y sin
     * esta distinción confundía la caída con una visita del usuario: el foco se quedaba clavado en
     * la columna tras cualquier cambio o pantalla de Deportes.
     *
     * Se distinguen por el origen: si el foco llega a la columna desde una vista que sigue en
     * pantalla (← o ATRÁS desde el contenido, o el menú principal), lo trajo el usuario; si la vista
     * de origen ya no existe o no hay ninguna, fue una caída y el estado anterior se conserva. Las
     * pulsaciones del usuario SOBRE la columna lo marcan también (ver buildSectionRail).
     */
    private fun trackRailFocusOrigin(b: FragmentTvOptionsBinding, oldFocus: View?, newFocus: View) {
        when {
            isUnder(b.tvOptionsContentRows, newFocus) || newFocus === b.tvOptionsContentBack ->
                railFocusByUser = false
            sectionViews.values.any { it === newFocus } ->
                if (oldFocus != null && oldFocus.isAttachedToWindow) railFocusByUser = true
        }
    }

    override fun onDestroyView() {
        bindingOrNull?.tvOptionsContentScroll?.viewTreeObserver
            ?.takeIf { it.isAlive }
            ?.removeOnGlobalFocusChangeListener(revealTopOnFirstRow)
        if (overlayMode != OverlayMode.NONE) {
            (activity as? TvMainActivity)?.setFullscreenContentOverlay(false)
            overlayMode = OverlayMode.NONE
        }
        generalSection.onDestroyView()
        listsSection.onDestroyView()
        if (::playbackSection.isInitialized) {
            playbackSection.onDestroyView()
        }
        if (::sportsSection.isInitialized) {
            sportsSection.onDestroyView()
        }
        if (::parentalSection.isInitialized) {
            parentalSection.onDestroyView()
        }
        if (::otherSection.isInitialized) {
            otherSection.onDestroyView()
        }
        TvOptionsFocus.release()
        super.onDestroyView()
    }

    override fun canHandleBack(): Boolean {
        if (binding.tvOptionsOverlay.isVisible) return true
        if (isEditingText()) return true
        return isFocusInContent()
    }

    /** El foco está en el panel de contenido (filas) o en la flecha "‹" de su encabezado. */
    private fun isFocusInContent(): Boolean {
        val focused = activity?.currentFocus ?: return false
        return isUnder(binding.tvOptionsContentRows, focused) || focused === binding.tvOptionsContentBack
    }

    override fun handleBack(): Boolean {
        if (binding.tvOptionsOverlay.isVisible) {
            return handleOverlayBack()
        }
        if (exitEditingTextIfNeeded()) return true
        if (isFocusInContent()) {
            // Deportes y Control parental gestionan su propia navegación interna (subpantallas):
            // si estamos en una, BACK vuelve a la pantalla anterior, no al rail de secciones.
            if (sectionBack()) return true
            sectionViews[currentSection]?.requestFocus()
            return true
        }
        return false
    }

    /** BACK dentro de la sección activa (subpantallas). `false` si la sección no tiene nada que deshacer. */
    private fun sectionBack(): Boolean = when (currentSection) {
        TvOptionsSection.SPORTS -> sportsSection.onBack()
        TvOptionsSection.PARENTAL -> parentalSection.onBack()
        else -> false
    }

    override fun openAddPlaylistWizard() {
        lastEditedPlaylistId = 0L
        showOverlay(
            mode = OverlayMode.ADD_WIZARD,
            titleRes = R.string.wizard_add_title,
            fragment = PlaylistWizardFragment.newInstance(embedded = true)
        )
    }

    override fun openPlaylistEditor(playlistId: Long) {
        lastEditedPlaylistId = playlistId
        showOverlay(
            mode = OverlayMode.EDITOR,
            titleRes = R.string.wizard_edit_title,
            fragment = TvOptionsPlaylistEditorFragment.newInstance(playlistId)
        )
    }

    /** ↑ desde la primera fila del editor / EPG → breadcrumb "‹". */
    fun focusOverlayBack(): Boolean = binding.tvOptionsOverlayBack.requestFocus()

    override fun overlayFragmentManager(): FragmentManager = childFragmentManager

    override fun refreshTvSettingsFocus(preferredFocus: View?) {
        if (overlayMode == OverlayMode.EDITOR) {
            val editor = childFragmentManager.findFragmentById(R.id.overlayContainer)
            if (editor is TvOptionsPlaylistEditorFragment) {
                preferredFocus?.requestFocus()
                    ?: binding.overlayContainer.post {
                        TvOptionsFocus.firstFocusableChild(
                            binding.overlayContainer.findViewById(R.id.tvOptionsEditorRows)
                                ?: binding.overlayContainer
                        )?.requestFocus()
                    }
            }
        }
    }

    fun closeOverlayFromChild() {
        if (childFragmentManager.backStackEntryCount > 0) {
            childFragmentManager.popBackStack(
                OVERLAY_BACK_STACK,
                FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
        } else {
            hideOverlayUi()
        }
    }

    private fun buildSectionRail() {
        val rail = binding.tvOptionsSectionRail
        rail.removeAllViews()
        val inflater = LayoutInflater.from(requireContext())
        val views = mutableListOf<TextView>()
        TvOptionsSection.entries.forEach { section ->
            val item = inflater.inflate(R.layout.item_tv_options_section, rail, false) as TextView
            item.id = View.generateViewId()
            item.text = getString(section.titleRes)
            item.isSelected = section == currentSection
            // Sin onClickListener: en TV, CENTER-UP dispararía performClick() y volvería a
            // reconstruir la sección aunque el onKey ya lo haya resuelto. Todo va por onKey.
            item.setOnKeyListener { _, keyCode, event ->
                // Una tecla pulsada SOBRE la columna: el usuario está aquí a propósito (ver
                // trackRailFocusOrigin). Cubre el arranque de la pantalla, donde el foco inicial
                // llega sin vista de origen.
                if (event.action == KeyEvent.ACTION_DOWN) railFocusByUser = true
                val handled = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                    keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                if (!handled) return@setOnKeyListener false
                // Consumir down Y up de las teclas que gestionamos (si no, el up hace performClick).
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener true
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        // → NUNCA cambia de sección ni recarga: solo devuelve el foco al contenido
                        // que se está mostrando, intacto. Cambiar de sección = SOLO con OK.
                        if (overlayMode == OverlayMode.NONE &&
                            binding.tvOptionsContentRows.isNotEmpty()
                        ) {
                            focusContentPanel()
                        } else {
                            // Contenido aún sin filas (sección que carga sus datos): el usuario SÍ
                            // ha pedido entrar; se entra en cuanto lleguen (ver onSectionRowsChanged).
                            enterContentWhenReady = true
                            selectSection(section, focusContent = true)
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER -> {
                        // OK = mostrar la sección, y el foco se QUEDA en esta columna (mismo criterio
                        // que Mi lista TV, a petición del usuario): antes OK metía el foco en la
                        // primera fila y un segundo OK, muy fácil de dar, la activaba sin querer. Al
                        // contenido se entra solo con →. OK sobre la sección ya mostrada no hace nada;
                        // mantenerlo pulsado tampoco (sin repetición, no se reconstruye en bucle).
                        if (event.repeatCount == 0 && section != currentSection) {
                            enterContentWhenReady = false
                            selectSection(section, focusContent = false)
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        (activity as? TvMainActivity)?.focusRailMenu()
                    }
                }
                true
            }
            rail.addView(item)
            sectionViews[section] = item
            views.add(item)
        }
        TvOptionsFocus.ensureViewIds(views)
        TvOptionsFocus.wireVerticalList(views)
    }

    /** Devuelve el foco al panel de contenido YA renderizado, sin reconstruirlo. Con reintento:
     *  bajo carga (`requestFocus` puede fallar) no debe quedarse en el rail. */
    private fun focusContentPanel(attempt: Int = 0) {
        val rows = binding.tvOptionsContentRows
        val took = TvOptionsFocus.focusFirstIn(rows) ||
            (binding.tvOptionsContentBack.isVisible && binding.tvOptionsContentBack.requestFocus())
        if (!took && attempt < 5) {
            rows.postDelayed({ focusContentPanel(attempt + 1) }, 50L)
        }
    }

    private fun selectSection(section: TvOptionsSection, focusContent: Boolean) {
        currentSection = section
        sectionViews.forEach { (s, view) -> view.isSelected = s == section }
        binding.tvOptionsContentTitle.text = getString(section.titleRes)
        // La flecha "‹" del encabezado solo existe dentro de subpantallas de Deportes; al cambiar
        // de sección siempre se oculta (Deportes la reactivará vía onTitleChange si procede).
        binding.tvOptionsContentBack.isVisible = false
        renderContent(
            section,
            if (focusContent) TvOptionsFocus.FocusPolicy.ENTER else TvOptionsFocus.FocusPolicy.REFRESH
        )
        // Cada sección se abre SIEMPRE por su primera fila. El panel de contenido es un único
        // NestedScrollView compartido por todas: sin esto conservaba el desplazamiento de la sección
        // anterior y la nueva aparecía empezada por la mitad. Ahora, y otra vez tras el layout: las
        // filas recién añadidas aún no están medidas y algunas secciones las pintan al llegar sus
        // datos. Solo aquí (cambio de sección), nunca en los re-render de la misma sección.
        val scroll = binding.tvOptionsContentScroll
        scroll.scrollTo(0, 0)
        scroll.post { if (currentSection == section) bindingOrNull?.tvOptionsContentScroll?.scrollTo(0, 0) }
    }

    private fun renderContent(section: TvOptionsSection, policy: TvOptionsFocus.FocusPolicy) {
        val rows = binding.tvOptionsContentRows
        rows.removeAllViews()
        // Todas las secciones pintan en ESTE mismo contenedor. Las que se repintan solas cuando
        // cambian sus datos sueltan aquí su referencia si no son la que se va a mostrar: si no, la
        // última visitada volvía a pintarse encima de la actual en cuanto cambiaba la configuración
        // en segundo plano ("estoy en General y de repente aparece Otros").
        if (section != TvOptionsSection.LISTS) listsSection.detach()
        if (section != TvOptionsSection.SPORTS) sportsSection.detach()
        if (section != TvOptionsSection.PARENTAL) parentalSection.detach()
        if (section != TvOptionsSection.OTHER) otherSection.detach()
        when (section) {
            TvOptionsSection.GENERAL -> generalSection.bind(rows)
            TvOptionsSection.LISTS -> listsSection.bind(rows)
            TvOptionsSection.PLAYBACK -> playbackSection.bind(rows)
            TvOptionsSection.SPORTS -> sportsSection.bind(rows)
            TvOptionsSection.PARENTAL -> parentalSection.bind(rows)
            TvOptionsSection.OTHER -> otherSection.bind(rows)
            TvOptionsSection.LEGAL -> legalSection.bind(rows)
        }
        bindContentFocus(rows, memo = null, policy = policy)
    }

    /** Re-render reactivo de una sección (emisión de ViewModel / cambio de visibilidad). */
    private fun onSectionRowsChanged(
        section: TvOptionsSection,
        memo: TvOptionsFocus.FocusMemo?,
        policy: TvOptionsFocus.FocusPolicy
    ) {
        if (currentSection == section && overlayMode == OverlayMode.NONE) {
            // Varias secciones cargan sus datos en segundo plano y, al llegar, avisan con ENTER
            // ("coloca el foco sí o sí"). Eso valía cuando OK entraba en el contenido; ahora OK deja
            // el foco en la columna de secciones, y ese ENTER tardío se lo llevaría a la primera
            // fila. Con el foco en la columna, ENTER solo se respeta si el usuario pidió entrar con
            // → antes de que hubiera filas ([enterContentWhenReady]); si no, se trata como REFRESH
            // (que nunca roba el foco de fuera del contenido). Dentro del contenido (subpantallas de
            // Deportes/Parental, etc.) todo sigue igual.
            val focusInRail = sectionViews.values.any { it.isFocused }
            val effective = if (
                policy == TvOptionsFocus.FocusPolicy.ENTER && focusInRail && railFocusByUser &&
                !enterContentWhenReady
            ) {
                TvOptionsFocus.FocusPolicy.REFRESH
            } else {
                policy
            }
            if (policy == TvOptionsFocus.FocusPolicy.ENTER) enterContentWhenReady = false
            bindContentFocus(binding.tvOptionsContentRows, memo, effective)
        }
    }

    /**
     * Único punto de cableado de foco del panel de contenido: delega en [TvOptionsFocus.bind]
     * añadiendo el destino IZQUIERDA (rail) y ARRIBA-en-primera-fila (rail).
     */
    private fun bindContentFocus(
        rows: LinearLayout,
        memo: TvOptionsFocus.FocusMemo?,
        policy: TvOptionsFocus.FocusPolicy
    ) {
        val items = mutableListOf<View>()
        val siblings = mutableMapOf<View, List<View>>()
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (!child.isVisible) continue
            if (child.isFocusable) {
                items.add(child)
            } else if (child is ViewGroup) {
                // Contenedor no focusable = fila de botones horizontales (Añadir + Limpiar): solo
                // el primer botón entra en la columna ↑/↓; al resto se llega con ←/→ desde él.
                val buttons = child.children.filter { it.isFocusable && it.isVisible }.toList()
                val leader = buttons.firstOrNull() ?: continue
                items.add(leader)
                if (buttons.size > 1) siblings[leader] = buttons.drop(1)
            }
        }
        val sectionView = sectionViews[currentSection]
        TvOptionsFocus.bind(
            container = rows,
            items = items,
            memo = memo,
            policy = policy,
            // ↑ en la primera fila: si hay encabezado con "‹" (subpantalla de Deportes) va ahí;
            // si no, al rail.
            onExitUp = {
                if (binding.tvOptionsContentBack.isVisible) {
                    binding.tvOptionsContentBack.requestFocus()
                } else {
                    sectionView?.requestFocus()
                }
            },
            leftTargetId = sectionView?.id ?: View.NO_ID,
            // Pantalla que entra vacía por carga async: NUNCA saltar al rail — solo al "‹" si lo
            // hay. Cuando lleguen los datos, la entrada pendiente mete el foco en el contenido.
            onEmptyEnter = {
                if (binding.tvOptionsContentBack.isVisible) binding.tvOptionsContentBack.requestFocus()
            },
            siblings = siblings
        )
        sectionView?.nextFocusRightId = items.firstOrNull()?.id ?: View.NO_ID
    }

    /** Cablea la flecha "‹" del encabezado de contenido (subpantallas de Deportes / Control parental). */
    private fun wireContentBack() {
        val back = binding.tvOptionsContentBack
        back.setOnClickListener { sectionBack() }
        back.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    sectionBack()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    TvOptionsFocus.firstFocusableChild(binding.tvOptionsContentRows)?.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    sectionViews[currentSection]?.requestFocus()
                    true
                }
                else -> false
            }
        }
    }

    private fun showOverlay(mode: OverlayMode, @StringRes titleRes: Int, fragment: Fragment) {
        overlayMode = mode
        binding.tvOptionsSectionRail.isVisible = false
        binding.tvOptionsContentScroll.isVisible = false
        binding.tvOptionsContentHeader.isVisible = false
        binding.tvOptionsTitle.isVisible = false
        binding.tvOptionsOverlay.isVisible = true
        (activity as? TvMainActivity)?.setFullscreenContentOverlay(true)
        if (mode == OverlayMode.ADD_WIZARD) (activity as? TvMainActivity)?.setSyncBannerSuppressed(true)

        // El overlay hereda el hueco del rail por partida doble (el de la pantalla de Opciones y el
        // suyo), todo a la izquierda: bien para el editor, que se alinea con su título, pero el
        // asistente es una columna CENTRADA y quedaba desplazada a la derecha del centro de la
        // pantalla. Con el rail oculto por el overlay, se compensa a la derecha lo que la pantalla
        // de Opciones ya deja a la izquierda y el contenido queda centrado de verdad.
        val root = binding.root
        val overlayStart = resources.getDimensionPixelSize(R.dimen.tv_content_start_inset)
        if (mode == OverlayMode.ADD_WIZARD) {
            binding.tvOptionsOverlay.setPaddingRelative(
                0,
                binding.tvOptionsOverlay.paddingTop,
                (root.paddingStart - root.paddingEnd).coerceAtLeast(0),
                binding.tvOptionsOverlay.paddingBottom
            )
        } else {
            binding.tvOptionsOverlay.setPaddingRelative(
                overlayStart,
                binding.tvOptionsOverlay.paddingTop,
                root.paddingEnd,
                binding.tvOptionsOverlay.paddingBottom
            )
        }

        when (mode) {
            OverlayMode.ADD_WIZARD -> {
                binding.tvOptionsOverlayTitleContainer.isVisible = false
                val params = binding.overlayContainer.layoutParams as ConstraintLayout.LayoutParams
                params.topToBottom = ConstraintLayout.LayoutParams.UNSET
                params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                params.topMargin = resources.getDimensionPixelSize(R.dimen.tv_content_vertical_padding)
                binding.overlayContainer.layoutParams = params
            }
            OverlayMode.EDITOR -> {
                binding.tvOptionsOverlayTitleContainer.isVisible = true
                binding.tvOptionsOverlayTitle.setText(titleRes)
                val params = binding.overlayContainer.layoutParams as ConstraintLayout.LayoutParams
                params.topToTop = ConstraintLayout.LayoutParams.UNSET
                params.topToBottom = binding.tvOptionsOverlayTitleContainer.id
                params.topMargin = 0
                binding.overlayContainer.layoutParams = params
            }
            OverlayMode.NONE -> Unit
        }

        childFragmentManager.beginTransaction()
            .replace(R.id.overlayContainer, fragment)
            .addToBackStack(OVERLAY_BACK_STACK)
            .commit()
        childFragmentManager.executePendingTransactions()
        binding.overlayContainer.post {
            focusOverlay(mode)
        }
    }

    private fun focusOverlay(mode: OverlayMode) {
        when (mode) {
            OverlayMode.EDITOR -> {
                // El editor coloca su propio foco inicial (TvOptionsPlaylistEditorFragment →
                // renderScreen ENTER). Aquí solo un fallback si el form aún no está construido,
                // para no competir con ese post.
                if (binding.overlayContainer.findFocus() == null) {
                    binding.tvOptionsOverlayBack.requestFocus()
                }
            }
            OverlayMode.ADD_WIZARD -> {
                binding.overlayContainer.findFocusableDescendant()?.requestFocus()
            }
            OverlayMode.NONE -> Unit
        }
    }

    private fun handleOverlayBack(): Boolean {
        val current = childFragmentManager.findFragmentById(R.id.overlayContainer)
        // Categorías/EPG son hijos del editor (tvOptionsEditorChildHost); el editor gestiona su back stack.
        if (current is TvOptionsPlaylistEditorFragment) {
            return current.onHostBack()
        }
        if (childFragmentManager.backStackEntryCount > 1) {
            childFragmentManager.popBackStack()
            return true
        }
        closeOverlayFromChild()
        return true
    }

    private fun hideOverlayUi() {
        val wasAddWizard = overlayMode == OverlayMode.ADD_WIZARD
        overlayMode = OverlayMode.NONE
        binding.tvOptionsOverlay.isVisible = false
        binding.tvOptionsSectionRail.isVisible = true
        binding.tvOptionsContentScroll.isVisible = true
        binding.tvOptionsContentHeader.isVisible = true
        binding.tvOptionsContentBack.isVisible = false
        binding.tvOptionsTitle.isVisible = true
        (activity as? TvMainActivity)?.setFullscreenContentOverlay(false)
        if (wasAddWizard) (activity as? TvMainActivity)?.setSyncBannerSuppressed(false)
        if (currentSection == TvOptionsSection.LISTS) {
            renderContent(TvOptionsSection.LISTS, TvOptionsFocus.FocusPolicy.REFRESH)
        }
        val memo = lastEditedPlaylistId
            .takeIf { it != 0L }
            ?.let { TvOptionsFocus.FocusMemo("lists:pl:$it", -1) }
        bindContentFocus(binding.tvOptionsContentRows, memo, TvOptionsFocus.FocusPolicy.ENTER)
    }

    private fun isEditingText(): Boolean {
        val focused = activity?.currentFocus
        return focused is EditText && focused.isCursorVisible
    }

    private fun exitEditingTextIfNeeded(): Boolean {
        val focused = activity?.currentFocus
        if (focused is EditText && focused.isCursorVisible) {
            val row = focused.parent as? View
            TvOptionsFocus.exitEditMode(focused)
            row?.requestFocus()
            return true
        }
        return false
    }

    private fun isUnder(parent: View, child: View): Boolean {
        var p: View? = child
        while (p != null) {
            if (p === parent) return true
            p = p.parent as? View
        }
        return false
    }

    private fun View.findFocusableDescendant(): View? {
        if (isFocusable && isShown) return this
        if (this is ViewGroup) {
            for (i in 0 until childCount) {
                getChildAt(i).findFocusableDescendant()?.let { return it }
            }
        }
        return null
    }

    companion object {
        private const val OVERLAY_BACK_STACK = "tv_options_overlay"
    }
}
