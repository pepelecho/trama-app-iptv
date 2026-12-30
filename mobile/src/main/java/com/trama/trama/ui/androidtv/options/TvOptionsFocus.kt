package com.trama.trama.ui.androidtv.options

import android.annotation.SuppressLint
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.view.isVisible
import com.trama.trama.R

/**
 * Utilidades de focus D-pad para Opciones TV v2.
 *
 * **Fuente única de verdad de la navegación con mando en Opciones TV** (F1 de la auditoría).
 * Todas las pantallas (shell, editor de listas, editor EPG, secciones General/Listas/Reproducción/
 * Deportes y sus subpantallas) pasan por [bind]. No debe existir otro gestor de foco paralelo.
 *
 * Contrato:
 *  - Una superficie interactiva = un nodo focusable; el teclado solo con OK.
 *  - Los IDs de vista son **estables**: se derivan de la identidad lógica de la fila (`view.tag`
 *    como String) y se conservan aunque el ViewModel vuelva a emitir y la fila se recree.
 *  - El foco se restaura por identidad lógica, no por posición.
 *  - Un `bind` = como máximo un `post{}` que aplica el foco una sola vez (se descarta el de un
 *    `bind` anterior si llega otro en el mismo frame).
 *
 * Falso positivo de lint (`StaticFieldLeak`): [currentEditing] es del proceso a propósito y se
 * limpia en [exitEditMode] y en [release] (`onDestroyView` de la pantalla de Opciones TV).
 */
@SuppressLint("StaticFieldLeak")
object TvOptionsFocus {

    /** Cómo debe colocarse el foco tras (re)construir un contenedor de filas. */
    enum class FocusPolicy {
        /** Navegación explícita del usuario hacia esta pantalla: colocar el foco sí o sí. */
        ENTER,

        /** Re-render reactivo (emisión de ViewModel, refresh de datos, cambio de visibilidad):
         *  conservar el foco lógico si estaba dentro; **nunca** robar el foco si estaba fuera. */
        REFRESH
    }

    /**
     * Instantánea del elemento enfocado ANTES de vaciar el contenedor. `null` ⇒ el foco no estaba
     * dentro del contenedor (en REFRESH esto significa "no tocar el foco").
     */
    data class FocusMemo(
        /** `view.tag` (String) de la fila enfocada, o `null` si no tenía. */
        val key: String?,
        /** Índice de la fila enfocada entre las filas focusables del contenedor, o -1. */
        val focusableIndex: Int
    )

    /**
     * Registro proceso-global de IDs estables por identidad lógica. La misma clave (`view.tag`)
     * devuelve siempre el mismo ID; claves distintas devuelven IDs distintos. Los valores vienen
     * de [View.generateViewId], que no colisiona con IDs de recursos aapt ni entre sí.
     */
    private val stableIds = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Asigna a [view] un ID estable:
     *  - si tiene `tag` String no vacío → ID determinista para esa identidad lógica;
     *  - si no → se genera una sola vez y se conserva mientras viva la instancia.
     *
     * Nunca regenera un ID ya asignado (regla F1.1).
     */
    fun assignStableId(view: View) {
        val key = view.tag as? String
        if (!key.isNullOrEmpty()) {
            view.id = stableIds.getOrPut(key) { View.generateViewId() }
        } else if (view.id == View.NO_ID) {
            view.id = View.generateViewId()
        }
    }

    /**
     * IDs estables para una lista de vistas. (Se conserva el nombre por compatibilidad con el rail
     * de secciones del shell.) Antes regeneraba los IDs en cada llamada — ahora son estables.
     */
    fun ensureViewIds(items: List<View>) {
        items.forEach { assignStableId(it) }
    }

    /**
     * Relaciones verticales por ID (`nextFocusUp/DownId`). No toca `OnKeyListener`: úsalo para
     * contenedores con manejo de teclas propio (p. ej. el rail de secciones del shell).
     */
    fun wireVerticalList(items: List<View>) {
        if (items.isEmpty()) return
        ensureViewIds(items)
        items.forEachIndexed { index, view ->
            val up = items.getOrNull(index - 1)
            val down = items.getOrNull(index + 1)
            view.nextFocusUpId = up?.id ?: view.id
            view.nextFocusDownId = down?.id ?: view.id
            if (view is ViewGroup && !view.hasFocus()) {
                // La fila completa es la superficie; los hijos no compiten por el foco.
                // No lo forzamos si un descendiente tiene el foco (campo en modo edición): eso
                // sacaría al usuario del teclado en un re-wire reactivo.
                view.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
        }
    }

    /**
     * Cablea una columna de filas para D-pad: IDs estables + `nextFocusUp/DownId` + navegación
     * ↑/↓ por referencia directa (robusta ante cambios de ID), preservando el listener de
     * activación (OK) guardado en [R.id.tag_tv_options_row_key].
     *
     * Las teclas de confirmación (OK/CENTER/ENTER) y ↑/↓ se **consumen SIEMPRE** (down, up y
     * repeticiones). Así:
     *  - `View.onKeyUp` nunca dispara `performClick()` → sin activación fantasma cuando el foco
     *    acaba de llegar a una fila (era la causa de "Actualizar lista" pulsándose sola).
     *  - Mantener OK no repite la acción (solo actúa en la primera pulsación, `repeatCount == 0`).
     *  - ↑ en la primera fila nunca deja que el sistema busque foco (podía caer en una vista
     *    oculta de otra pantalla).
     *
     * @param onExitUp qué hacer al pulsar ↑ en la primera fila (volver al rail / breadcrumb).
     */
    /**
     * Mueve el foco a [target] si sigue siendo un destino válido (adjunto, visible y focusable).
     * Si no (p. ej. una fila de sugerencia que se quitó tras cablear), intenta la búsqueda de foco
     * del sistema desde [from]. Devuelve `true` si el foco acabó moviéndose.
     */
    private fun moveFocusTo(target: View?, from: View, direction: Int): Boolean {
        if (target != null && target.isAttachedToWindow && target.isShown &&
            (target.isFocusable || (target is ViewGroup && target.descendantFocusability !=
                ViewGroup.FOCUS_BLOCK_DESCENDANTS))
        ) {
            if (target.requestFocus()) return true
        }
        return from.focusSearch(direction)?.requestFocus() == true
    }

    /**
     * @param siblings filas de botones horizontales: clave = botón "líder" (el único que forma
     *  parte de la columna ↑/↓, p. ej. "Guardar"); valor = resto de botones de su fila en orden
     *  visual (p. ej. Cancelar, Eliminar). A los hermanos SOLO se llega con ←/→ desde el líder;
     *  ↑/↓ desde un hermano se comporta como desde el líder.
     */
    fun wireColumn(
        items: List<View>,
        onExitUp: (() -> Unit)? = null,
        siblings: Map<View, List<View>> = emptyMap()
    ) {
        if (items.isEmpty()) return
        wireVerticalList(items)
        items.forEachIndexed { index, view ->
            val up = items.getOrNull(index - 1)
            val down = items.getOrNull(index + 1)
            val rowSiblings = siblings[view].orEmpty()
            if (rowSiblings.isNotEmpty()) {
                wireButtonRow(listOf(view) + rowSiblings, up, down, onExitUp)
                return@forEachIndexed
            }
            val activate = view.getTag(R.id.tag_tv_options_row_key) as? View.OnKeyListener
            view.setOnKeyListener { v, keyCode, event ->
                val isDown = event.action == KeyEvent.ACTION_DOWN
                val firstPress = isDown && event.repeatCount == 0
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (firstPress) activate?.onKey(v, keyCode, event)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        // moveFocusTo ya recurre a focusSearch si `down` quedó obsoleto — nunca deja
                        // la navegación muerta.
                        if (isDown) moveFocusTo(down, v, View.FOCUS_DOWN)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (isDown && !moveFocusTo(up, v, View.FOCUS_UP)) {
                            onExitUp?.invoke()
                        }
                        true
                    }
                    // Otras teclas (p. ej. BACK para salir de un campo en edición): las gestiona el
                    // listener de activación si quiere.
                    else -> activate?.onKey(v, keyCode, event) == true
                }
            }
        }
    }

    /**
     * Fila de botones horizontal ([buttons] en orden visual; el primero es el líder de la columna).
     * ←/→ se mueven SOLO entre los botones de la fila (saltando los ocultos/deshabilitados) y se
     * consumen siempre — salvo ← en el líder, que sigue su `nextFocusLeftId` (rail). Sin esto, ←
     * desde un botón secundario ("Limpiar") heredaba el destino IZQUIERDA del shell y saltaba al
     * rail de secciones en vez de volver al botón principal.
     */
    private fun wireButtonRow(
        buttons: List<View>,
        up: View?,
        down: View?,
        onExitUp: (() -> Unit)?
    ) {
        ensureViewIds(buttons)
        val leader = buttons.first()
        fun usable(v: View) = v.isShown && v.isFocusable && v.isEnabled
        buttons.forEachIndexed { index, button ->
            if (button !== leader) {
                button.nextFocusUpId = leader.nextFocusUpId
                button.nextFocusDownId = leader.nextFocusDownId
                button.nextFocusLeftId = buttons[index - 1].id
            }
            button.nextFocusRightId = buttons.getOrNull(index + 1)?.id ?: button.id
            val activate = button.getTag(R.id.tag_tv_options_row_key) as? View.OnKeyListener
            button.setOnKeyListener { v, keyCode, event ->
                val isDown = event.action == KeyEvent.ACTION_DOWN
                val firstPress = isDown && event.repeatCount == 0
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (firstPress) activate?.onKey(v, keyCode, event)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        // Sin fila debajo: quedarse en el botón (nunca focusSearch hacia un hermano).
                        if (isDown && down != null) moveFocusTo(down, v, View.FOCUS_DOWN)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (isDown && !moveFocusTo(up, v, View.FOCUS_UP)) {
                            onExitUp?.invoke()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (isDown) buttons.drop(index + 1).firstOrNull(::usable)?.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (button === leader) {
                            false
                        } else {
                            if (isDown) buttons.take(index).lastOrNull(::usable)?.requestFocus()
                            true
                        }
                    }
                    else -> activate?.onKey(v, keyCode, event) == true
                }
            }
        }
    }

    /**
     * Captura la fila enfocada del contenedor ANTES de vaciarlo. Llamar justo antes de
     * `removeAllViews()`.
     */
    fun captureFocus(container: ViewGroup): FocusMemo? {
        val focused = container.findFocus() ?: return null
        var row: View = focused
        while (true) {
            val parent = row.parent
            if (parent === container) break
            row = parent as? View ?: return null
        }
        // Fila de botones (contenedor sin tag): la identidad es la del botón enfocado.
        val key = (row.tag as? String) ?: (focused.tag as? String)
        var index = -1
        var focusableCount = 0
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child === row) {
                index = focusableCount
                break
            }
            if (child.isFocusable && child.isVisible) focusableCount++
        }
        return FocusMemo(key, index)
    }

    /**
     * Punto de entrada único: cablea [items] dentro de [container] y coloca el foco **una vez**
     * según [policy] y [memo].
     *
     * @param items filas focusables ya añadidas a [container] (el llamante decide cuáles son
     *  focusables — respeta lógica especial por diseño, p. ej. el pie de acciones del editor).
     * @param memo instantánea previa de [captureFocus] (o una construida a mano para restaurar a
     *  una fila concreta al retroceder de nivel).
     * @param onExitUp ↑ en la primera fila.
     * @param leftTargetId si != NO_ID, `nextFocusLeftId` de todas las filas (volver al rail).
     */
    fun bind(
        container: ViewGroup,
        items: List<View>,
        memo: FocusMemo?,
        policy: FocusPolicy,
        onExitUp: (() -> Unit)? = null,
        leftTargetId: Int = View.NO_ID,
        onEmptyEnter: (() -> Unit)? = onExitUp,
        // Filas de botones horizontales (ver [wireColumn]): los hermanos NO están en [items] y
        // solo se alcanzan con ←/→ desde su líder.
        siblings: Map<View, List<View>> = emptyMap()
    ) {
        wireColumn(items, onExitUp, siblings)
        if (leftTargetId != View.NO_ID) {
            items.forEach { it.nextFocusLeftId = leftTargetId }
        }

        // Si hay un campo de texto EN EDICIÓN (cursor visible) dentro del contenedor, el usuario está
        // escribiendo: no tocar el foco por nada (ni síncrono ni en el post). Un `bind` reactivo que
        // llega justo después de que el usuario pulse OK sobre el campo robaba el foco del EditText a
        // la fila → el teclado quedaba "no served" y el campo bloqueado.
        if (isEditingWithin(container)) return

        val seq = ((container.getTag(R.id.tag_tv_options_focus_seq) as? Int) ?: 0) + 1
        container.setTag(R.id.tag_tv_options_focus_seq, seq)

        // Un re-render con el foco en un botón hermano ("Limpiar") lo restaura por su tag.
        val extra = siblings.values.flatten()

        // Colocación del foco AHORA (síncrona) + un `post` de respaldo por si el layout aún no está.
        placeFocus(container, items, memo, policy, onEmptyEnter, extra)
        container.post {
            if (container.getTag(R.id.tag_tv_options_focus_seq) != seq) return@post
            if (isEditingWithin(container)) return@post
            placeFocus(container, items, memo, policy, onEmptyEnter, extra)
        }
    }

    private fun placeFocus(
        container: ViewGroup,
        items: List<View>,
        memo: FocusMemo?,
        policy: FocusPolicy,
        onEmptyEnter: (() -> Unit)?,
        extraTargets: List<View> = emptyList()
    ) {
        val focusedInContainer = container.findFocus()

        if (items.isEmpty()) {
            // Pantalla sin filas (carga async). En ENTER, el foco al "‹" si lo hay; NUNCA al rail.
            if (policy == FocusPolicy.ENTER && focusedInContainer == null &&
                container.rootView?.findFocus() == null
            ) {
                onEmptyEnter?.invoke()
            }
            return
        }

        when (policy) {
            FocusPolicy.ENTER -> {
                // Entrada explícita: el foco DEBE quedar en el contenido. Si ya hay ALGO enfocado
                // dentro del contenedor (el usuario ya navegó), no lo movemos. Si no, probar el
                // destino y, si no lo toma (jank / touch mode), recorrer las filas hasta que una lo
                // acepte.
                if (focusedInContainer != null) return
                val ordered = resolveTarget(items, memo, extraTargets)?.let { t -> listOf(t) + items.filter { it !== t } }
                    ?: items
                ordered.firstOrNull { it.requestFocus() }
            }
            FocusPolicy.REFRESH -> {
                // El usuario ya está navegando el contenido → no tocar.
                if (focusedInContainer != null) return
                // `memo != null` ⇒ el foco ESTABA dentro del contenedor justo antes de este
                // re-render (lo captura `captureFocus()` ANTES del `removeAllViews()`). El rebuild
                // lo ha desplazado —normalmente al rail de secciones— así que hay que devolverlo a
                // su fila lógica. Sin esto, "entrar en Deportes y que lleguen las cifras (nº de
                // canales / prioridad)" tiraba el foco al menú izquierdo. Es el contrato original
                // de REFRESH (ver doc de [FocusPolicy] / [FocusMemo]).
                if (memo == null && container.rootView?.findFocus() != null) {
                    // El foco estaba fuera del contenido A PROPÓSITO (rail, "‹", otra sección) y
                    // sigue vivo ahí: no robarlo.
                    return
                }
                // memo != null (rebuild que desplazó el foco) o foco perdido de toda la ventana.
                (resolveTarget(items, memo, extraTargets) ?: items.first()).requestFocus()
            }
        }
    }

    /**
     * Coloca el foco en la primera fila focusable de [container] que lo acepte. Devuelve `true` si
     * alguna lo tomó (o ya estaba dentro). Recorre todas por si la primera falla (jank / touch mode).
     */
    fun focusFirstIn(container: ViewGroup): Boolean {
        if (container.findFocus() != null) return true
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (!child.isShown) continue
            if (child.isFocusable && child.requestFocus()) return true
            if (child is ViewGroup && child.descendantFocusability != ViewGroup.FOCUS_BLOCK_DESCENDANTS &&
                focusFirstIn(child)
            ) return true
        }
        return false
    }

    /** ¿El foco de [container] está en un EditText en modo edición (cursor visible)? */
    private fun isEditingWithin(container: ViewGroup): Boolean {
        val f = container.findFocus()
        return f is EditText && f.isCursorVisible
    }

    /** Restauración determinista: misma identidad → fila más cercana por índice → primera. */
    private fun resolveTarget(
        items: List<View>,
        memo: FocusMemo?,
        extraTargets: List<View> = emptyList()
    ): View? {
        if (items.isEmpty()) return null
        if (memo == null) return items.first()
        memo.key?.let { key ->
            (items + extraTargets).firstOrNull { it.tag == key }?.let { return it }
        }
        if (memo.focusableIndex >= 0) {
            return items[memo.focusableIndex.coerceIn(0, items.lastIndex)]
        }
        return items.first()
    }

    /**
     * EditText en modo edición ahora mismo (como máximo uno en toda la pantalla de Opciones).
     * Se limpia en [exitEditMode] y, en el peor caso (el usuario sale con un campo a medio
     * editar), en [release] desde `onDestroyView()` de la pantalla de Opciones TV.
     */
    @SuppressLint("StaticFieldLeak")
    private var currentEditing: EditText? = null

    /**
     * Campo de texto TV: la fila es focusable; el EditText interno no compite por el foco.
     * OK → modo edición + IME. BACK (en edición) → cierra IME y vuelve a navegar la fila.
     *
     * @param onEditExit se llama al SALIR del modo edición (BACK / OK / cierre del IME). Se usa,
     *  p. ej., para abrir el diálogo de sugerencias de autocompletado con el texto ya escrito.
     */
    fun installFieldRow(
        row: ViewGroup,
        editText: EditText,
        onActivated: (() -> Unit)? = null,
        onEditExit: (() -> Unit)? = null
    ) {
        editText.isFocusable = false
        editText.isFocusableInTouchMode = false
        editText.showSoftInputOnFocus = false
        editText.isCursorVisible = false
        editText.isClickable = false

        row.isFocusable = true
        row.isFocusableInTouchMode = true
        row.isClickable = true
        row.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        // Cada fila con su propio estado de fondo (el StateListDrawable del recurso comparte
        // ConstantState entre filas → sin mutate(), dos filas podían "quedarse" con el aro verde).
        row.background?.mutate()

        row.setOnClickListener {
            enterEditMode(row, editText, onEditExit)
            onActivated?.invoke()
        }
        val keyListener = View.OnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@OnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    enterEditMode(row, editText, onEditExit)
                    onActivated?.invoke()
                    true
                }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (editText.isCursorVisible) {
                        exitEditMode(editText)
                        row.requestFocus()
                        onEditExit?.invoke()
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
        row.setTag(R.id.tag_tv_options_row_key, keyListener)
        row.setOnKeyListener(keyListener)
    }

    fun enterEditMode(row: View, editText: EditText, onExit: (() -> Unit)? = null) {
        // Garantía: solo un EditText en edición a la vez (evita dos cursores / dos filas resaltadas).
        currentEditing?.takeIf { it !== editText }?.let { exitEditMode(it) }
        currentEditing = editText

        if (row is ViewGroup) {
            row.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        editText.isFocusable = true
        editText.isFocusableInTouchMode = true
        editText.isCursorVisible = true
        editText.setSelection(editText.text?.length ?: 0)
        editText.requestFocus()
        val imm = editText.context.getSystemService(InputMethodManager::class.java)
        editText.post {
            // Si algo robó el foco entre este `post` y ahora (jank, re-render), re-asegurarlo: sin
            // esto el IME sale "not served" y el campo queda bloqueado hasta reiniciar.
            if (!editText.isFocused && editText.isFocusable) {
                (editText.parent as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                editText.requestFocus()
            }
            if (editText.isFocused && editText.isCursorVisible) {
                imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        val leaveEditMode: () -> Unit = {
            exitEditMode(editText)
            if (row is ViewGroup) row.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            row.requestFocus()
            onExit?.invoke()
        }
        // Una sola pulsación de Atrás cierra teclado + sale de edición (ver TvFieldEditText).
        (editText as? TvFieldEditText)?.onImeBack = {
            if (editText.isCursorVisible) { leaveEditMode(); true } else false
        }
        editText.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    // Con el IME ya oculto (no lo capturó), cualquiera de estas sale de edición y
                    // deja que la fila navegue en la siguiente pulsación.
                    leaveEditMode()
                    true
                }
                else -> false
            }
        }
        editText.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val wasEditing = editText.isCursorVisible
                exitEditMode(editText)
                if (row is ViewGroup) {
                    row.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                }
                // Devolver el foco a la fila SOLO si nadie más lo ha tomado (IME cerrado por gesto).
                // Si el foco ya fue a otra vista, NO lo robamos → evita dos filas resaltadas.
                if (wasEditing && row.isShown) {
                    val current = row.rootView?.findFocus()
                    if (current == null || current === editText) row.requestFocus()
                    onExit?.invoke()
                }
            }
        }
    }

    fun exitEditMode(editText: EditText) {
        // Quitar los listeners ANTES de tocar isFocusable (que puede disparar onFocusChange).
        editText.onFocusChangeListener = null
        editText.setOnKeyListener(null)
        (editText as? TvFieldEditText)?.onImeBack = null
        val imm = editText.context.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(editText.windowToken, 0)
        editText.isCursorVisible = false
        val row = editText.parent as? ViewGroup
        // Si el EditText tiene el foco AHORA, entregárselo a la fila de forma determinista ANTES de
        // quitarle `focusable`. Si no, `setFocusable(false)` dispara un `clearFocus()` que hace una
        // búsqueda de foco desde la raíz y puede dejarlo en el rail / en una fila arbitraria — y la
        // fila se queda "en verde" sin poder volver a entrar en edición.
        if (editText.isFocused && row != null) {
            row.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            row.requestFocus()
        }
        editText.isFocusable = false
        editText.isFocusableInTouchMode = false
        row?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        if (currentEditing === editText) currentEditing = null
    }

    /**
     * Suelta la referencia estática al `EditText` en edición sin tocar la vista (puede estar ya
     * destruida). Llamar desde `onDestroyView()` de la pantalla de Opciones TV: si el usuario sale
     * con un campo a medio editar, evita que este objeto (vive todo el proceso) retenga esa vista.
     */
    fun release() {
        currentEditing = null
    }

    /**
     * Primera vista focusable bajo [root], saltándose cualquier subárbol cuya raíz no esté
     * `VISIBLE` (p. ej. el `NestedScrollView` del editor cuando hay un hijo — categorías/EPG —
     * encima). Así nunca se devuelve una fila que `requestFocus()` no podría enfocar.
     */
    fun firstFocusableChild(root: ViewGroup): View? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            if (child.isFocusable) return child
            if (child is ViewGroup) {
                firstFocusableChild(child)?.let { return it }
            }
        }
        return null
    }
}
