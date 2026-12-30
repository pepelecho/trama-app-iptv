package com.trama.trama.ui.androidtv.epg

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import android.widget.FrameLayout

/**
 * Raíz del contenido de un `PopupWindow` de la guía TV que necesita decidir por sí misma qué hace
 * BACK, en vez de dejar que el `PopupWindow` se cierre entero.
 *
 * POR QUÉ HACE FALTA (verificado contra AOSP `android14-release`, `PopupWindow.java`,
 * `PopupDecorView.dispatchKeyEvent()`): el decor privado que el `PopupWindow` pone POR ENCIMA de
 * nuestro contenido intercepta `KEYCODE_BACK`/`KEYCODE_ESCAPE` en `dispatchKeyEvent()` -- el
 * `ACTION_DOWN` lo consume sin repartirlo a los hijos (solo arranca el "tracking") y en el
 * `ACTION_UP` llama a `dismiss()`. Es decir, un `View.OnKeyListener` de BACK puesto en el contenido
 * del popup NUNCA se ejecuta: el evento no baja hasta él. Y un `OnBackInvokedCallback` propio
 * tampoco sirve en esta app: sin `android:enableOnBackInvokedCallback="true"` en el manifiesto,
 * `WindowOnBackInvokedDispatcher.Checker` rechaza el registro (logcat: "OnBackInvokedCallback is
 * not enabled for the application") y el sistema invoca en su lugar el callback de compatibilidad
 * de `ViewRootImpl`, que sintetiza un `KEYCODE_BACK` DOWN+UP clásico dentro de la ventana del popup
 * -- que vuelve a caer en el `PopupDecorView` de arriba.
 *
 * EL GANCHO: `dispatchKeyEventPreIme()`. `ViewRootImpl` entrega cada tecla primero por la etapa
 * pre-IME (`ViewPreImeInputStage`), que recorre la cadena de FOCO desde el decor hacia abajo
 * (`ViewGroup.dispatchKeyEventPreIme()`), ANTES de la etapa post-IME donde vive el
 * `dispatchKeyEvent()` del decor. Como esta vista es el contenido del popup y el foco siempre está
 * dentro de ella, ve BACK antes que el decor y puede quedárselo. Vale igual para el BACK sintetizado
 * de Android 13+ (`enqueueInputEvent` pasa por las mismas etapas) que para la tecla física real de
 * versiones anteriores: un único mecanismo para todo el rango de `minSdk`.
 *
 * SEMÁNTICA: solo se toca el `ACTION_UP`, y solo si el tracking de BACK está activo en el
 * `KeyEvent.DispatcherState` de la ventana (único para todas las vistas de la ventana). El
 * `ACTION_DOWN` NO se consume nunca aquí: sigue su camino normal (etapa IME y después el decor,
 * que es quien arranca el tracking). Si [onBackKey] devuelve `true`, el UP se consume aquí y el
 * popup sigue abierto. Si devuelve `false` (o no hay handler), el UP llega al `PopupDecorView`, que
 * ve el tracking que él mismo arrancó y cierra el popup exactamente como siempre -- el
 * comportamiento de sistema NO se reimplementa, solo se le da al contenido la oportunidad de
 * adelantarse.
 *
 * POR QUÉ NO CONSUMIR EL DOWN (fallo real con el teclado abierto en el campo "Nombre"): el IME
 * recibe las teclas por la etapa IME de ESTA ventana, después de la pre-IME, y trata BACK igual
 * que el decor (`InputMethodService.onKeyDown()`: `handleBack(false)` + `startTracking()`;
 * `onKeyUp()`: solo si `isTracking()`). Si la pre-IME se queda el DOWN, el teclado nunca lo ve, su
 * UP no cuenta como pulsación completa y no se oculta; el UP cae al decor con el tracking activo y
 * se cierra el panel entero. Dejando pasar el DOWN, con el teclado visible el IME consume DOWN y UP
 * (solo se oculta el teclado; el tracking de esta ventana nunca arranca y aquí no se hace nada), y
 * sin teclado el decor arranca el tracking y la decisión vuelve a [onBackKey] en el UP.
 */
class EpgPopupRootLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** Devuelve `true` si BACK queda resuelto dentro del popup; `false` = que el popup se cierre como siempre. */
    var onBackKey: (() -> Boolean)? = null

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_ESCAPE) {
            return super.dispatchKeyEventPreIme(event)
        }
        val state = keyDispatcherState ?: return super.dispatchKeyEventPreIme(event)
        // El DOWN pasa de largo siempre (ver cabecera: el IME y el decor lo necesitan). Solo se
        // decide en el UP, y solo si alguien de esta ventana (el decor) arrancó el tracking en el
        // DOWN; con el teclado abierto no lo arranca nadie, porque el IME se queda ambos eventos.
        if (event.action == KeyEvent.ACTION_UP && state.isTracking(event) && !event.isCanceled &&
            onBackKey?.invoke() == true
        ) {
            // Resuelto dentro del popup: cierra el tracking (marca el UP como atendido) y consume el
            // evento, así el decor no lo ve y el popup sigue abierto.
            state.handleUpEvent(event)
            return true
        }
        // No resuelto aquí: el UP sigue al decor, que lo ve con el tracking activo y aplica su
        // cierre por defecto.
        return super.dispatchKeyEventPreIme(event)
    }
}
