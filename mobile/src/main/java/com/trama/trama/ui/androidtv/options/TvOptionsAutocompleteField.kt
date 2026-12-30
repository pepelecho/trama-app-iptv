package com.trama.trama.ui.androidtv.options

import com.trama.trama.ui.common.extensions.clearGlideSafely
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.ui.fragments.settings.SportsAutocompleteItem

/**
 * Campo de texto TV con **desplegable de autocompletado en línea** (deporte / liga-torneo /
 * equipo-jugador). Mismo componente y aspecto en Prioridad de deportes y en el editor de evento
 * destacado.
 *
 * Las sugerencias son filas normales insertadas justo DEBAJO del campo (cabecera "SUGERENCIAS" +
 * icono + etiqueta), con sangría y fondo propio para distinguirlas de la lista.
 *
 * Flujo (mando):
 *  1. OK sobre el campo → teclado, escribes.
 *  2. Al cerrar el teclado (una pulsación de Atrás, ver [TvFieldEditText]) aparece el desplegable
 *     bajo el campo y el foco se queda en el campo.
 *  3. `↓` entra en la 1ª sugerencia · `↑↓` navega · `OK` rellena · `↑` desde la 1ª vuelve al campo.
 *  4. `↑` desde el campo sube a la fila anterior (cerrando el desplegable).
 */
class TvOptionsAutocompleteField(
    private val parent: ViewGroup,
    label: CharSequence,
    initialValue: String,
    hint: CharSequence?,
    fieldTag: String,
    private val onTextChanged: (String) -> Unit,
    private val onSuggestionsChanged: () -> Unit = {}
) {

    private val ctx = parent.context

    val fieldRow: View = TvOptionsRows
        .fieldRow(parent, label, initialValue, hint, onEditExit = { rebuildSuggestions(notifyShell = true) })
        .also { it.tag = fieldTag }

    private val editText: EditText = fieldRow.findViewById(R.id.etOptionsFieldValue)
    private val suggestionViews = mutableListOf<View>()
    private var catalog: List<SportsAutocompleteItem> = emptyList()
    private var suppressWatcher = false
    private var userTyped = false
    /** Mientras se resuelve un `pick`: no notificar al shell hasta dejar el foco en el campo. */
    private var picking = false

    var onPicked: (SportsAutocompleteItem) -> Unit = {}

    init {
        editText.doAfterTextChanged {
            if (suppressWatcher) return@doAfterTextChanged
            userTyped = true
            onTextChanged(currentText())
            // Sugerencias EN VIVO a partir de la 2ª letra, mientras el teclado está abierto: se
            // añaden bajo el campo pero SIN re-cablear el shell (eso robaría el foco al EditText y
            // cerraría el teclado). Se hacen navegables al cerrar el teclado (onEditExit).
            if (editText.isFocused && currentText().trim().length >= MIN_QUERY) {
                rebuildSuggestions(notifyShell = false)
            }
        }
        fieldRow.setOnFocusChangeListener { _, hasFocus ->
            // Al salir del campo hacia una fila que NO es una sugerencia → limpiar el desplegable.
            // En un post: este aviso llega a MITAD del cambio de foco, cuando aún no hay nada
            // enfocado; limpiar ahí re-cableaba la pantalla, que mandaba el foco a la primera fila
            // y la dejaba «enfocada» a la vez que la de destino (imposible volver a entrar en ella).
            if (!hasFocus) fieldRow.post {
                if (!fieldRow.isFocused && suggestionViews.none { it.hasFocus() }) clearSuggestions()
            }
        }
    }

    fun currentText(): String = editText.text?.toString().orEmpty()

    fun setText(value: String) {
        suppressWatcher = true
        editText.setText(value)
        suppressWatcher = false
        userTyped = false
        onTextChanged(value)
        clearSuggestions()
    }

    fun setCatalog(items: List<SportsAutocompleteItem>, @Suppress("UNUSED_PARAMETER") autocompleteEnabled: Boolean = true) {
        catalog = items
        // El catálogo llega de forma asíncrona (equipos/ligas) y el ViewModel puede re-emitir por
        // cosas ajenas. Sólo repintamos las sugerencias mientras se ESCRIBE (foco en el EditText).
        // Si el usuario ya está navegando el campo o el desplegable con el mando, no tocamos nada:
        // reconstruir robaría el foco (rebote input <-> sugerencia / campo que se queda "colgado").
        // El nuevo catálogo se aplicará en la siguiente pulsación de tecla.
        if (editText.isFocused && currentText().trim().length >= MIN_QUERY) {
            rebuildSuggestions(notifyShell = false)
        }
    }

    fun hasSuggestions(): Boolean = suggestionViews.isNotEmpty()

    fun clearSuggestions() {
        if (suggestionViews.isEmpty()) return
        suggestionViews.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        suggestionViews.clear()
        if (!picking) onSuggestionsChanged()
    }

    fun focusField() {
        fieldRow.requestFocus()
    }

    private fun rebuildSuggestions(notifyShell: Boolean) {
        if (!userTyped) return
        // Si el usuario ya está navegando por las sugerencias (foco en una fila del desplegable),
        // NO reconstruir: quitar y volver a añadir las vistas le robaría el foco y lo devolvería
        // al campo (rebote input <-> sugerencia). Los rebuilds sólo tienen sentido mientras se
        // escribe (foco en el EditText) o antes de mostrar el desplegable.
        if (suggestionViews.any { it.hasFocus() }) return
        suggestionViews.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        suggestionViews.clear()

        val query = currentText()
        val matches = if (query.isNotBlank()) {
            catalog.asSequence()
                .filter { it.matches(query) }
                .distinctBy { it.label }
                .take(MAX_SUGGESTIONS)
                .toList()
        } else {
            emptyList()
        }

        val fieldIndex = parent.indexOfChild(fieldRow)
        if (matches.isNotEmpty() && fieldIndex >= 0) {
            val inflater = LayoutInflater.from(ctx)
            var insertAt = fieldIndex + 1

            val header = inflater.inflate(R.layout.item_tv_options_autocomplete_header, parent, false)
            parent.addView(header, insertAt++)
            suggestionViews.add(header)

            matches.forEachIndexed { index, item ->
                val row = inflater.inflate(R.layout.item_tv_options_autocomplete, parent, false)
                row.findViewById<TextView>(R.id.tvAutocompleteLabel).text = item.label
                val icon = row.findViewById<ImageView>(R.id.ivAutocompleteIcon)
                if (!item.imageUrl.isNullOrBlank()) {
                    icon.imageTintList = null
                    Glide.with(icon).load(item.imageUrl).fitCenter()
                        .placeholder(R.drawable.ic_search).error(R.drawable.ic_search).into(icon)
                } else {
                    icon.clearGlideSafely()
                    icon.setImageResource(R.drawable.ic_search)
                    icon.imageTintList = android.content.res.ColorStateList
                        .valueOf(ctx.getColor(R.color.text_muted))
                }
                row.tag = "${fieldRow.tag}:sug:$index"
                TvOptionsRows.wireActivate(row) { pick(item) }
                parent.addView(row, insertAt++)
                suggestionViews.add(row)
            }
        }
        if (suggestionViews.isNotEmpty()) scrollFieldTowardTop()
        if (notifyShell) {
            // Cablear las filas de sugerencia en el shell. El foco lo resuelve TvOptionsFocus.bind()
            // a partir del foco capturado (campo o sugerencia); NO forzarlo aquí con un post{} que
            // se ejecuta un frame después y provoca el rebote hacia el campo.
            onSuggestionsChanged()
        }
    }

    private fun scrollFieldTowardTop() {
        var v: View? = parent
        while (v != null && v !is NestedScrollView && v !is android.widget.ScrollView) {
            v = v.parent as? View
        }
        val y = (fieldRow.top - dp(12)).coerceAtLeast(0)
        (v as? NestedScrollView)?.smoothScrollTo(0, y)
        (v as? android.widget.ScrollView)?.smoothScrollTo(0, y)
    }

    private fun pick(item: SportsAutocompleteItem) {
        // 1. Quitar el desplegable y aplicar el valor SIN notificar al shell todavía.
        // 2. Dejar el foco en el campo.
        // 3. AHORA notificar: `bind()` capturará el foco ya asentado en el campo y no lo moverá.
        picking = true
        try {
            clearSuggestions()
            onPicked(item)
            fieldRow.requestFocus()
        } finally {
            picking = false
        }
        onSuggestionsChanged()
    }

    private fun dp(value: Int): Int = (value * ctx.resources.displayMetrics.density).toInt()

    private companion object {
        const val MAX_SUGGESTIONS = 8
        const val MIN_QUERY = 2
    }
}
