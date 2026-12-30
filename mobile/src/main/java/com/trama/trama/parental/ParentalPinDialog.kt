package com.trama.trama.parental

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.ui.common.TvButtonFocus

object ParentalPinDialog {

    private enum class SetupStep {
        ENTER,
        CONFIRM
    }

    fun showVerify(
        activity: Activity,
        storedPin: String,
        message: String? = null,
        onSuccess: () -> Unit,
        onCancel: (() -> Unit)? = null
    ): androidx.appcompat.app.AlertDialog? {
        if (activity.isFinishing || activity.isDestroyed) return null

        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_parental_pin, null)
        val titleView = content.findViewById<TextView>(R.id.tvParentalPinTitle)
        val messageView = content.findViewById<TextView>(R.id.tvParentalPinMessage)
        val errorView = content.findViewById<TextView>(R.id.tvParentalPinError)
        val cancelButton = content.findViewById<MaterialButton>(R.id.btnParentalPinCancel)
        val digitViews = listOf(
            content.findViewById(R.id.pinDigit1),
            content.findViewById(R.id.pinDigit2),
            content.findViewById(R.id.pinDigit3),
            content.findViewById<TextView>(R.id.pinDigit4)
        )

        titleView.setText(R.string.parental_pin_verify_title)
        messageView.text = message ?: activity.getString(R.string.parental_pin_verify_message)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(content)
            .setCancelable(true)
            .create()

        fun showError(messageRes: Int) {
            errorView.setText(messageRes)
            errorView.isVisible = true
        }

        fun clearError() {
            errorView.isVisible = false
            errorView.text = ""
        }

        lateinit var entry: PinKeypadEntry
        entry = PinKeypadEntry(
            digitViews = digitViews,
            keypadRoot = content.findViewById(R.id.parentalPinKeypad),
            onComplete = { entered ->
                if (ParentalPinValidator.matches(storedPin, entered)) {
                    dialog.dismiss()
                    onSuccess()
                } else {
                    showError(R.string.parental_pin_incorrect)
                    entry.clear()
                }
            }
        )

        cancelButton.setOnClickListener {
            dialog.dismiss()
            onCancel?.invoke()
        }
        dialog.setOnCancelListener { onCancel?.invoke() }
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        sizeWindowForTv(activity, dialog)
        focusKeypadForTv(activity, content)
        entry.clear()
        clearError()
        return dialog
    }

    /**
     * TV: el foco inicial iba al único botón Material del diálogo ("Cancelar"), así que un OK
     * despistado cerraba el diálogo. Se coloca en la tecla "0" del teclado (petición explícita).
     * En móvil (modo táctil) no tiene efecto visible.
     */
    private fun focusKeypadForTv(activity: Activity, content: View) {
        if (!com.trama.trama.core.util.AppLocale.isTelevision(activity)) return
        content.findViewById<MaterialButton>(R.id.btnParentalPinCancel)?.let { TvButtonFocus.apply(it) }
        val key = content.findViewById<View>(R.id.btnPin0) ?: return
        key.post { key.requestFocus() }
    }

    /**
     * TV: ancho de ventana explícito para el layout de dos columnas (layout-television). La
     * pantalla de TV mide 960x540dp (1080p a 320dpi): el problema real era la ALTURA, la versión
     * de una columna superaba los 540dp y el sistema recortaba el teclado por abajo. Con dos
     * columnas el diálogo se queda en unos 260dp de alto y necesita anchura, no altura.
     */
    private fun sizeWindowForTv(activity: Activity, dialog: androidx.appcompat.app.AlertDialog) {
        if (!com.trama.trama.core.util.AppLocale.isTelevision(activity)) return
        val widthPx = (TV_DIALOG_WIDTH_DP * activity.resources.displayMetrics.density).toInt()
        dialog.window?.setLayout(widthPx, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private const val TV_DIALOG_WIDTH_DP = 600

    fun showSetup(
        activity: Activity,
        onSuccess: (String) -> Unit,
        onCancel: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_parental_pin, null)
        val titleView = content.findViewById<TextView>(R.id.tvParentalPinTitle)
        val messageView = content.findViewById<TextView>(R.id.tvParentalPinMessage)
        val errorView = content.findViewById<TextView>(R.id.tvParentalPinError)
        val cancelButton = content.findViewById<MaterialButton>(R.id.btnParentalPinCancel)
        val digitViews = listOf(
            content.findViewById(R.id.pinDigit1),
            content.findViewById(R.id.pinDigit2),
            content.findViewById(R.id.pinDigit3),
            content.findViewById<TextView>(R.id.pinDigit4)
        )

        titleView.setText(R.string.parental_pin_setup_title)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(content)
            .setCancelable(true)
            .create()

        var step = SetupStep.ENTER
        var firstPin: String? = null
        lateinit var entry: PinKeypadEntry

        fun showError(messageRes: Int) {
            errorView.setText(messageRes)
            errorView.isVisible = true
        }

        fun clearError() {
            errorView.isVisible = false
            errorView.text = ""
        }

        fun bindStep() {
            clearError()
            entry.clear()
            when (step) {
                SetupStep.ENTER -> {
                    messageView.text = activity.getString(R.string.parental_pin_setup_message)
                }
                SetupStep.CONFIRM -> {
                    messageView.text = activity.getString(R.string.parental_pin_confirm_message)
                }
            }
        }

        entry = PinKeypadEntry(
            digitViews = digitViews,
            keypadRoot = content.findViewById(R.id.parentalPinKeypad),
            onComplete = { entered ->
                when (step) {
                    SetupStep.ENTER -> {
                        firstPin = entered
                        step = SetupStep.CONFIRM
                        bindStep()
                    }
                    SetupStep.CONFIRM -> {
                        if (entered == firstPin) {
                            dialog.dismiss()
                            onSuccess(entered)
                        } else {
                            showError(R.string.parental_pin_mismatch)
                            step = SetupStep.ENTER
                            firstPin = null
                            bindStep()
                        }
                    }
                }
            }
        )

        cancelButton.setOnClickListener {
            dialog.dismiss()
            onCancel?.invoke()
        }
        dialog.setOnCancelListener { onCancel?.invoke() }
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        sizeWindowForTv(activity, dialog)
        focusKeypadForTv(activity, content)
        bindStep()
    }

    private class PinKeypadEntry(
        private val digitViews: List<TextView>,
        keypadRoot: View,
        private val onComplete: (String) -> Unit
    ) {
        private val builder = StringBuilder()

        init {
            val digitButtons = listOf(
                keypadRoot.findViewById(R.id.btnPin0),
                keypadRoot.findViewById(R.id.btnPin1),
                keypadRoot.findViewById(R.id.btnPin2),
                keypadRoot.findViewById(R.id.btnPin3),
                keypadRoot.findViewById(R.id.btnPin4),
                keypadRoot.findViewById(R.id.btnPin5),
                keypadRoot.findViewById(R.id.btnPin6),
                keypadRoot.findViewById(R.id.btnPin7),
                keypadRoot.findViewById(R.id.btnPin8),
                keypadRoot.findViewById<TextView>(R.id.btnPin9)
            )
            digitButtons.forEachIndexed { index, button ->
                button.setOnClickListener {
                    appendDigit(index.toString())
                }
            }
            keypadRoot.findViewById<View>(R.id.btnPinDelete).setOnClickListener {
                deleteLast()
            }
        }

        fun clear() {
            builder.clear()
            refreshDigits()
        }

        private fun appendDigit(digit: String) {
            if (builder.length >= ParentalPinValidator.PIN_LENGTH) return
            builder.append(digit)
            refreshDigits()
            if (builder.length == ParentalPinValidator.PIN_LENGTH) {
                onComplete(builder.toString())
            }
        }

        private fun deleteLast() {
            if (builder.isEmpty()) return
            builder.deleteCharAt(builder.lastIndex)
            refreshDigits()
        }

        private fun refreshDigits() {
            digitViews.forEachIndexed { index, view ->
                view.text = if (index < builder.length) "•" else ""
                view.isSelected = index == builder.length
            }
        }
    }
}
