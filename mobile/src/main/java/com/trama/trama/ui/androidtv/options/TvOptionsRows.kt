package com.trama.trama.ui.androidtv.options

import android.annotation.SuppressLint
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.isVisible
import com.trama.trama.R

/** Handle para sincronizar un toggle sin disparar onToggle. */
class TvOptionsToggleHandle(
    val view: View,
    private val setEnabledInternal: (Boolean) -> Unit
) {
    fun setChecked(value: Boolean) = setEnabledInternal(value)
    fun isChecked(): Boolean = view.getTag(R.id.tag_tv_options_toggle_state) as? Boolean ?: false
}

/** Factory de filas TV: una superficie = un nodo de focus. */
object TvOptionsRows {

    fun actionRow(
        parent: ViewGroup,
        title: CharSequence,
        subtitle: CharSequence? = null,
        trailing: CharSequence? = null,
        showChevron: Boolean = true,
        onActivate: () -> Unit
    ): View {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_row, parent, false)
        bindRowChrome(view, title, subtitle, trailing, showChevron)
        wireActivate(view, onActivate)
        return view
    }

    fun toggleRow(
        parent: ViewGroup,
        title: CharSequence,
        subtitle: CharSequence? = null,
        initiallyOn: Boolean,
        onToggle: (Boolean) -> Unit
    ): TvOptionsToggleHandle {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_row, parent, false)
        var enabled = initiallyOn
        var suppress = false
        fun render() {
            view.setTag(R.id.tag_tv_options_toggle_state, enabled)
            bindRowChrome(view = view, title = title, subtitle = subtitle, trailing = null, showChevron = false)
            bindSwitch(view, enabled)
        }
        render()
        wireActivate(view) {
            if (suppress) return@wireActivate
            enabled = !enabled
            render()
            onToggle(enabled)
        }
        return TvOptionsToggleHandle(view) { value ->
            if (enabled == value) return@TvOptionsToggleHandle
            suppress = true
            enabled = value
            render()
            suppress = false
        }
    }

    /**
     * Fila con switch cuyo estado lo gestiona el llamante (canales, selección de deportes…):
     * OK ejecuta [onActivate]; el switch solo refleja [checked].
     */
    fun switchRow(
        parent: ViewGroup,
        title: CharSequence,
        subtitle: CharSequence? = null,
        checked: Boolean,
        onActivate: () -> Unit
    ): View {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_row, parent, false)
        bindRowChrome(view, title, subtitle, trailing = null, showChevron = false)
        bindSwitch(view, checked)
        wireActivate(view, onActivate)
        return view
    }

    fun setRowChecked(view: View, checked: Boolean) = bindSwitch(view, checked)

    // Switch nativo a propósito, no interactivo (misma decisión que el XML, ya marcada ahí con
    // tools:ignore="UseSwitchCompatOrMaterialXml,TouchTargetSizeCheck").
    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private fun bindSwitch(view: View, checked: Boolean) {
        val switch = view.findViewById<Switch>(R.id.tvOptionsRowSwitch) ?: return
        switch.isVisible = true
        switch.setOnCheckedChangeListener(null)
        switch.isChecked = checked
        switch.jumpDrawablesToCurrentState()
        // El switch no es interactivo; la fila entera gestiona OK.
        switch.setOnCheckedChangeListener(NoOpSwitchListener)
    }

    private val NoOpSwitchListener = CompoundButton.OnCheckedChangeListener { _, _ -> }

    fun fieldRow(
        parent: ViewGroup,
        label: CharSequence,
        initialValue: CharSequence = "",
        hint: CharSequence? = null,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        onEditExit: (() -> Unit)? = null
    ): View {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_field_row, parent, false) as ViewGroup
        val labelView = view.findViewById<TextView>(R.id.tvOptionsFieldLabel)
        val editText = view.findViewById<EditText>(R.id.etOptionsFieldValue)
        labelView.text = label
        editText.setText(initialValue)
        editText.inputType = inputType
        // Siempre se fija (null = sin ejemplo): el layout trae por defecto el ejemplo de la guía EPG
        // («Ej: Guía principal») y se colaba en cualquier campo sin ejemplo propio (usuario, contraseña...).
        editText.hint = hint
        TvOptionsFocus.installFieldRow(view, editText, onEditExit = onEditExit)
        return view
    }

    fun header(parent: ViewGroup, title: CharSequence): View {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_header, parent, false)
        (view as TextView).text = title
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        view.isClickable = false
        return view
    }

    /** Nota aclaratoria de un bloque (tarjeta informativa, no focusable): ver item_tv_options_note. */
    fun note(parent: ViewGroup, text: CharSequence): View {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_note, parent, false)
        view.findViewById<TextView>(R.id.tvOptionsNoteText).text = text
        return view
    }

    /** Texto suelto en gris, sin tarjeta ni icono (a propósito: la tarjeta de [note] no encaja
     *  para un simple pie informativo como "Trama · Versión x"). No focusable. */
    fun plainText(parent: ViewGroup, text: CharSequence): View = TextView(parent.context).apply {
        this.text = text
        setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_muted))
        textSize = 14f
        isFocusable = false
        isClickable = false
        val density = resources.displayMetrics.density
        setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (12 * density).toInt())
    }

    fun primaryAction(
        parent: ViewGroup,
        label: CharSequence,
        onActivate: () -> Unit
    ): View {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_primary_action, parent, false)
        (view as TextView).text = label
        view.setTextColor(parent.context.getColorStateList(R.color.tv_primary_btn_text))
        wireActivate(view, onActivate)
        return view
    }

    /** Botón de acción destructiva en línea (icono de papelera + texto rojo). */
    fun destructiveAction(
        parent: ViewGroup,
        label: CharSequence,
        onActivate: () -> Unit
    ): View {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_options_destructive_action, parent, false)
        (view as TextView).text = label
        wireActivate(view, onActivate)
        return view
    }

    fun fieldValue(row: View): String =
        row.findViewById<EditText>(R.id.etOptionsFieldValue)?.text?.toString().orEmpty()

    fun setFieldValue(row: View, value: CharSequence) {
        row.findViewById<EditText>(R.id.etOptionsFieldValue)?.setText(value)
    }

    fun updateTrailing(view: View, trailing: CharSequence?) {
        val trailingView = view.findViewById<TextView>(R.id.tvOptionsRowTrailing) ?: return
        if (trailing.isNullOrBlank()) {
            trailingView.isVisible = false
        } else {
            trailingView.isVisible = true
            trailingView.text = trailing
        }
    }

    fun updateTitle(view: View, title: CharSequence) {
        view.findViewById<TextView>(R.id.tvOptionsRowTitle)?.text = title
    }

    fun updateSubtitle(view: View, subtitle: CharSequence?) {
        val subtitleView = view.findViewById<TextView>(R.id.tvOptionsRowSubtitle) ?: return
        if (subtitle.isNullOrBlank()) {
            subtitleView.isVisible = false
        } else {
            subtitleView.isVisible = true
            subtitleView.text = subtitle
        }
    }

    private fun bindRowChrome(
        view: View,
        title: CharSequence,
        subtitle: CharSequence?,
        trailing: CharSequence?,
        showChevron: Boolean
    ) {
        view.findViewById<TextView>(R.id.tvOptionsRowTitle).text = title
        val subtitleView = view.findViewById<TextView>(R.id.tvOptionsRowSubtitle)
        if (subtitle.isNullOrBlank()) {
            subtitleView.isVisible = false
        } else {
            subtitleView.isVisible = true
            subtitleView.text = subtitle
        }
        updateTrailing(view, trailing)
        view.findViewById<ImageView>(R.id.ivOptionsRowChevron).isVisible = showChevron
    }

    /** Activa con click/OK y guarda el listener en [R.id.tag_tv_options_row_key] para ↑↓. */
    fun wireActivate(view: View, onActivate: () -> Unit) {
        // Fondo mutado por fila: el StateListDrawable del recurso comparte ConstantState, y sin esto
        // dos filas podían mostrar el aro de foco a la vez.
        view.background?.mutate()
        view.setOnClickListener { onActivate() }
        val keyListener = View.OnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@OnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    onActivate()
                    true
                }
                else -> false
            }
        }
        view.setTag(R.id.tag_tv_options_row_key, keyListener)
        view.setOnKeyListener(keyListener)
    }
}
