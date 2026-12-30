package com.trama.trama.ui.androidtv.epg

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CalendarView
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.recording.RecordingManager
import com.trama.trama.recording.RecordingRepeatDays
import com.trama.trama.recording.RecordingScheduleConstraints
import com.trama.trama.recording.RecordingStorageAccessDialog
import com.trama.trama.recording.RecordingStorageAccessStatus
import com.trama.trama.recording.ScheduleRecordingRequest
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale

/**
 * "Programar grabación" adaptado a TV: MISMA funcionalidad que el formulario de móvil
 * (`ScheduleRecordingDialog`, sin tocarlo): fecha por calendario, hora por selector, duración en
 * horas/minutos y repetición por día de la semana; con controles D-pad reales en vez de los
 * diálogos táctiles de móvil. Cada fila de la lista principal abre su propio editor a pantalla
 * partida dentro del mismo panel (`CalendarView` para la fecha, `TimePicker` en modo spinner para
 * la hora, dos `NumberPicker` para la duración, una lista de `CheckedTextView` para los días).
 * Sin botones Cancelar/Aceptar: BACK dentro de un editor aplica el valor actual del control y
 * vuelve a la lista (no descarta -- no hay "cancelar", solo "seguir editando otro campo"); BACK en
 * la lista principal cierra el panel entero. "Nombre" sigue siendo texto libre (EditText), como en
 * móvil.
 *
 * BACK: el `PopupWindow` tiene su PROPIA ventana, al margen de `TvMainActivity`/`BackPressHelper`/
 * `EpgGuideFragment.handleBack()` -- mientras el panel está abierto, la política de BACK de la app
 * ni siquiera recibe el evento, y en cuanto se cierra vuelve a aplicarse sola. Dentro de esa
 * ventana, el decor privado del `PopupWindow` consume BACK antes de que llegue a nuestro contenido
 * (por eso un `OnKeyListener` aquí nunca se ejecuta) y lo cierra entero. La raíz del layout es
 * [EpgPopupRootLayout], que ve la tecla ANTES que ese decor (etapa pre-IME) y nos deja decidir "un
 * paso atrás" (aplicar el editor abierto y volver a la lista) o dejar que se cierre como siempre.
 * Ver el comentario de cabecera de esa clase para el detalle verificado contra AOSP.
 */
object EpgScheduleRecordingMenu {

    /** Día ISO (`java.time.DayOfWeek`) emparejado con su bit de `RecordingRepeatDays`, lunes primero. */
    private val WEEK_DAYS = listOf(
        DayOfWeek.MONDAY to RecordingRepeatDays.MONDAY,
        DayOfWeek.TUESDAY to RecordingRepeatDays.TUESDAY,
        DayOfWeek.WEDNESDAY to RecordingRepeatDays.WEDNESDAY,
        DayOfWeek.THURSDAY to RecordingRepeatDays.THURSDAY,
        DayOfWeek.FRIDAY to RecordingRepeatDays.FRIDAY,
        DayOfWeek.SATURDAY to RecordingRepeatDays.SATURDAY,
        DayOfWeek.SUNDAY to RecordingRepeatDays.SUNDAY
    )
    private val ALL_DAYS_MASK = WEEK_DAYS.fold(0) { mask, (_, bit) -> mask or bit }
    private val MINUTE_STEP_VALUES = (0..55 step 5).map { "%02d".format(it) }.toTypedArray()

    // Sin parent real: es el contenido de un PopupWindow que todavía no existe cuando se infla.
    @SuppressLint("InflateParams")
    fun show(
        activity: Activity,
        lifecycleOwner: LifecycleOwner,
        anchor: View,
        recordingManager: RecordingManager,
        baseRequest: ScheduleRecordingRequest,
        channelName: String
    ) {
        val root = LayoutInflater.from(activity).inflate(R.layout.panel_epg_schedule_recording, null) as EpgPopupRootLayout
        val panel = root.findViewById<View>(R.id.epgSchedulePanel)
        root.findViewById<TextView>(R.id.epgScheduleChannelChip).text = channelName

        val mainScroll = root.findViewById<ScrollView>(R.id.epgScheduleScroll)
        val dateRow = root.findViewById<View>(R.id.epgScheduleDateRow)
        val dateValue = root.findViewById<TextView>(R.id.epgScheduleDateValue)
        val timeRow = root.findViewById<View>(R.id.epgScheduleTimeRow)
        val timeValue = root.findViewById<TextView>(R.id.epgScheduleTimeValue)
        val durationRow = root.findViewById<View>(R.id.epgScheduleDurationRow)
        val durationValue = root.findViewById<TextView>(R.id.epgScheduleDurationValue)
        val repeatRow = root.findViewById<View>(R.id.epgScheduleRepeatRow)
        val repeatValue = root.findViewById<TextView>(R.id.epgScheduleRepeatValue)
        val nameInput = root.findViewById<EditText>(R.id.epgScheduleNameInput)
        val submitRow = root.findViewById<TextView>(R.id.epgScheduleSubmit)

        val dateEditor = root.findViewById<View>(R.id.epgScheduleDateEditor)
        val calendar = root.findViewById<CalendarView>(R.id.epgScheduleCalendar)
        val timeEditor = root.findViewById<View>(R.id.epgScheduleTimeEditor)
        val timePicker = root.findViewById<TimePicker>(R.id.epgScheduleTimePicker)
        val durationEditor = root.findViewById<View>(R.id.epgScheduleDurationEditor)
        val hoursPicker = root.findViewById<NumberPicker>(R.id.epgScheduleDurationHours)
        val minutesPicker = root.findViewById<NumberPicker>(R.id.epgScheduleDurationMinutes)
        val repeatEditor = root.findViewById<View>(R.id.epgScheduleRepeatEditor)
        val repeatDaysContainer = root.findViewById<LinearLayout>(R.id.epgScheduleRepeatDaysContainer)

        val editors = listOf(mainScroll, dateEditor, timeEditor, durationEditor, repeatEditor)
        fun showOnly(target: View) {
            editors.forEach { it.visibility = if (it === target) View.VISIBLE else View.GONE }
        }
        fun backToMain(focusRow: View) {
            showOnly(mainScroll)
            root.post { focusRow.requestFocus() }
        }

        timePicker.setIs24HourView(true)
        hoursPicker.minValue = 0
        hoursPicker.maxValue = 12
        minutesPicker.minValue = 0
        minutesPicker.maxValue = MINUTE_STEP_VALUES.size - 1
        minutesPicker.displayedValues = MINUTE_STEP_VALUES

        val dayViews = WEEK_DAYS.map { (day, _) ->
            val view = LayoutInflater.from(activity).inflate(R.layout.item_epg_schedule_day, repeatDaysContainer, false) as CheckedTextView
            view.text = day.getDisplayName(TextStyle.FULL, Locale.getDefault()).replaceFirstChar { it.titlecase(Locale.getDefault()) }
            view.setOnClickListener { view.toggle() }
            view.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { view.toggle(); true }
                    else -> false
                }
            }
            repeatDaysContainer.addView(view)
            view
        }

        var startAtMs = baseRequest.startAtEpochMs
        var durationMinutes = baseRequest.durationMinutes
        var repeatMask = 0
        nameInput.setText(baseRequest.name)

        val zone = ZoneId.systemDefault()
        val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
        val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

        fun refreshDate() { dateValue.text = dateFormat.format(Instant.ofEpochMilli(startAtMs).atZone(zone)) }
        fun refreshTime() { timeValue.text = timeFormat.format(Instant.ofEpochMilli(startAtMs).atZone(zone)) }
        fun refreshDuration() { durationValue.text = "%d:%02d".format(durationMinutes / 60, durationMinutes % 60) }
        fun refreshRepeat() {
            repeatValue.text = when {
                repeatMask == 0 -> activity.getString(R.string.epg_schedule_repeat_off)
                repeatMask == ALL_DAYS_MASK -> activity.getString(R.string.epg_schedule_repeat_daily)
                else -> WEEK_DAYS.filter { (_, bit) -> repeatMask and bit != 0 }
                    .joinToString(", ") { (day, _) -> day.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
            }
        }
        refreshDate(); refreshTime(); refreshDuration(); refreshRepeat()

        // Acota el alto de la lista principal si el panel no cabe entero en la pantalla (los
        // editores, ocultos ahora, no cuentan para esta medida) -- mismo criterio que
        // EpgProgramDescriptionPopup.
        panel.measure(
            View.MeasureSpec.makeMeasureSpec((panel.layoutParams as FrameLayout.LayoutParams).width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.UNSPECIFIED
        )
        val maxHeightPx = (activity.resources.displayMetrics.heightPixels * 0.9f).toInt()
        if (panel.measuredHeight > maxHeightPx) {
            val chrome = panel.measuredHeight - mainScroll.measuredHeight
            mainScroll.layoutParams = mainScroll.layoutParams.apply { height = (maxHeightPx - chrome).coerceAtLeast(0) }
        }

        val popup = PopupWindow(root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, true).apply {
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        }

        fun buildRequest(): ScheduleRecordingRequest = baseRequest.copy(
            name = nameInput.text?.toString()?.takeIf { it.isNotBlank() } ?: baseRequest.name,
            startAtEpochMs = startAtMs,
            durationMinutes = durationMinutes,
            repeatDaysMask = repeatMask
        )

        fun submit() {
            popup.dismiss()
            lifecycleOwner.lifecycleScope.launch {
                val status = recordingManager.evaluateReady()
                if (status != RecordingStorageAccessStatus.Ready) {
                    RecordingStorageAccessDialog.show(activity, status)
                    return@launch
                }
                recordingManager.scheduleRecording(buildRequest()).fold(
                    onSuccess = { Toast.makeText(activity, R.string.tv_recording_scheduled, Toast.LENGTH_SHORT).show() },
                    onFailure = { Toast.makeText(activity, R.string.tv_recording_error, Toast.LENGTH_SHORT).show() }
                )
            }
        }

        fun activate(row: View, action: () -> Unit) {
            row.setOnClickListener { action() }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { action(); true }
                    else -> false
                }
            }
        }

        // ---- Fecha: CalendarView (el valor se aplica en vivo, según se navega el calendario) ----
        calendar.setOnDateChangeListener { _, year, month, dayOfMonth ->
            startAtMs = Calendar.getInstance().apply {
                timeInMillis = startAtMs
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month)
                set(Calendar.DAY_OF_MONTH, dayOfMonth)
            }.timeInMillis
        }
        activate(dateRow) {
            calendar.date = startAtMs
            showOnly(dateEditor)
            root.post { calendar.requestFocus() }
        }

        // ---- Hora: TimePicker ----
        activate(timeRow) {
            val current = Instant.ofEpochMilli(startAtMs).atZone(zone)
            timePicker.hour = current.hour
            timePicker.minute = current.minute
            showOnly(timeEditor)
            root.post { timePicker.requestFocus() }
        }
        fun commitTime() {
            startAtMs = Calendar.getInstance().apply {
                timeInMillis = startAtMs
                set(Calendar.HOUR_OF_DAY, timePicker.hour)
                set(Calendar.MINUTE, timePicker.minute)
            }.timeInMillis
            refreshTime()
        }

        // ---- Duración: dos NumberPicker (horas 0-12, minutos 0-55 cada 5) ----
        activate(durationRow) {
            hoursPicker.value = (durationMinutes / 60).coerceIn(0, 12)
            minutesPicker.value = ((durationMinutes % 60) / 5).coerceIn(0, MINUTE_STEP_VALUES.size - 1)
            showOnly(durationEditor)
            root.post { hoursPicker.requestFocus() }
        }
        fun commitDuration() {
            val total = hoursPicker.value * 60 + minutesPicker.value * 5
            durationMinutes = total.coerceAtLeast(RecordingScheduleConstraints.MIN_DURATION_MINUTES)
            refreshDuration()
        }

        // ---- Repetir: un CheckedTextView por día ----
        activate(repeatRow) {
            dayViews.forEachIndexed { i, view -> view.isChecked = repeatMask and WEEK_DAYS[i].second != 0 }
            showOnly(repeatEditor)
            root.post { dayViews.first().requestFocus() }
        }
        fun commitRepeat() {
            repeatMask = dayViews.foldIndexed(0) { i, mask, view -> if (view.isChecked) mask or WEEK_DAYS[i].second else mask }
            refreshRepeat()
        }

        submitRow.setOnClickListener { submit() }
        submitRow.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { submit(); true }
                else -> false
            }
        }

        // BACK, un paso: si hay un editor abierto, aplica su valor actual (fecha/hora/duración/
        // repetir) y vuelve a la lista -- no hay "cancelar": es la única forma de salir de un
        // editor, y siempre guarda lo elegido hasta ese momento -> `true` (BACK resuelto aquí, el
        // panel sigue abierto). Si ya estaba en la lista no hay nada que deshacer -> `false`, y el
        // PopupWindow se cierra por su comportamiento de sistema de siempre (ver EpgPopupRootLayout).
        // Es el ÚNICO receptor de BACK del panel: la ventana del popup no comparte el dispatcher de
        // la Activity, así que mientras está abierto la política global (BackPressHelper) no
        // interviene, y al cerrarse vuelve a regir sin que haya que restaurar nada.
        root.onBackKey = {
            when {
                dateEditor.isVisible -> { refreshDate(); backToMain(dateRow); true }
                timeEditor.isVisible -> { commitTime(); backToMain(timeRow); true }
                durationEditor.isVisible -> { commitDuration(); backToMain(durationRow); true }
                repeatEditor.isVisible -> { commitRepeat(); backToMain(repeatRow); true }
                else -> false
            }
        }

        popup.setOnDismissListener { anchor.requestFocus() }

        popup.showAtLocation(anchor, Gravity.FILL, 0, 0)
        // Igual que EpgProgramDescriptionPopup: recién mostrado, el panel puede no estar aún
        // medido/adjunto -- requestFocus() síncrono aquí no hace nada, y ninguna fila llega a
        // recibir el foco (por eso ↑/↓/OK no respondían). Un post lo resuelve.
        root.post { dateRow.requestFocus() }
    }
}
