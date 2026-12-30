package com.trama.trama.recording

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.view.LayoutInflater
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.TramaApplication
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object ScheduleRecordingDialog {

    data class Defaults(
        val name: String,
        val startAtEpochMs: Long,
        val durationMinutes: Int,
        val repeatDaysMask: Int = 0,
        val programStartTime: Long? = null,
        val programEndTime: Long? = null
    )

    fun show(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        target: RecordingChannelTarget,
        defaults: Defaults,
        onScheduled: (() -> Unit)? = null
    ) {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_schedule_recording, null)
        val channelLabel = content.findViewById<TextView>(R.id.tvScheduleRecordingChannel)
        val nameInput = content.findViewById<EditText>(R.id.etScheduleRecordingName)
        val dateButton = content.findViewById<TextView>(R.id.btnScheduleRecordingDate)
        val timeButton = content.findViewById<TextView>(R.id.btnScheduleRecordingTime)
        val hoursSpinner = content.findViewById<Spinner>(R.id.spScheduleRecordingHours)
        val minutesSpinner = content.findViewById<Spinner>(R.id.spScheduleRecordingMinutes)
        val submitButton = content.findViewById<Button>(R.id.btnScheduleRecordingSubmit)

        val dayButtons = listOf(
            content.findViewById<TextView>(R.id.tvRepeatMon) to RecordingRepeatDays.MONDAY,
            content.findViewById<TextView>(R.id.tvRepeatTue) to RecordingRepeatDays.TUESDAY,
            content.findViewById<TextView>(R.id.tvRepeatWed) to RecordingRepeatDays.WEDNESDAY,
            content.findViewById<TextView>(R.id.tvRepeatThu) to RecordingRepeatDays.THURSDAY,
            content.findViewById<TextView>(R.id.tvRepeatFri) to RecordingRepeatDays.FRIDAY,
            content.findViewById<TextView>(R.id.tvRepeatSat) to RecordingRepeatDays.SATURDAY,
            content.findViewById<TextView>(R.id.tvRepeatSun) to RecordingRepeatDays.SUNDAY
        )

        channelLabel.text = context.getString(
            R.string.dialog_schedule_recording_channel,
            target.channelName
        )

        val calendar = Calendar.getInstance().apply { timeInMillis = defaults.startAtEpochMs }
        val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

        nameInput.setText(defaults.name)
        updateDateTimeButtons(dateButton, timeButton, calendar, dateFormat, timeFormat)

        val hours = (0..12).map { "%02d".format(it) }
        val minutes = (0..55 step 5).map { "%02d".format(it) }
        setupDurationSpinner(context, hoursSpinner, hours)
        setupDurationSpinner(context, minutesSpinner, minutes)
        val normalizedDuration = defaults.durationMinutes
            .coerceAtLeast(RecordingScheduleConstraints.MIN_DURATION_MINUTES)
        hoursSpinner.setSelection((normalizedDuration / 60).coerceIn(0, 12))
        minutesSpinner.setSelection(((normalizedDuration % 60) / 5).coerceIn(0, minutes.lastIndex))

        val selectedDays = mutableSetOf<Int>()
        dayButtons.forEach { (button, bit) ->
            val selected = defaults.repeatDaysMask and bit != 0
            if (selected) selectedDays.add(bit)
            styleDayButton(button, selected)
            button.setOnClickListener {
                if (selectedDays.contains(bit)) {
                    selectedDays.remove(bit)
                    styleDayButton(button, false)
                } else {
                    selectedDays.add(bit)
                    styleDayButton(button, true)
                }
            }
        }

        dateButton.setOnClickListener {
            DatePickerDialog(
                context,
                { _, year, month, day ->
                    calendar.set(Calendar.YEAR, year)
                    calendar.set(Calendar.MONTH, month)
                    calendar.set(Calendar.DAY_OF_MONTH, day)
                    updateDateTimeButtons(dateButton, timeButton, calendar, dateFormat, timeFormat)
                },
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        timeButton.setOnClickListener {
            TimePickerDialog(
                context,
                { _, hour, minute ->
                    calendar.set(Calendar.HOUR_OF_DAY, hour)
                    calendar.set(Calendar.MINUTE, minute)
                    calendar.set(Calendar.SECOND, 0)
                    calendar.set(Calendar.MILLISECOND, 0)
                    updateDateTimeButtons(dateButton, timeButton, calendar, dateFormat, timeFormat)
                },
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                true
            ).show()
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(content)
            .setCancelable(true)
            .create()

        submitButton.setOnClickListener {
            val durationMinutes = hoursSpinner.selectedItem.toString().toInt() * 60 +
                minutesSpinner.selectedItem.toString().toInt()
            if (durationMinutes < RecordingScheduleConstraints.MIN_DURATION_MINUTES) {
                Toast.makeText(
                    context,
                    R.string.dialog_schedule_recording_duration_min_error,
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            val repeatMask = selectedDays.fold(0) { acc, bit -> acc or bit }
            val request = ScheduleRecordingRequest(
                target = target,
                name = nameInput.text?.toString().orEmpty(),
                startAtEpochMs = calendar.timeInMillis,
                durationMinutes = durationMinutes,
                repeatDaysMask = repeatMask,
                programStartTime = defaults.programStartTime,
                programEndTime = defaults.programEndTime
            )
            submitButton.isEnabled = false
            submitButton.text = context.getString(R.string.dialog_schedule_recording_submitting)
            lifecycleOwner.lifecycleScope.launch {
                val manager = TramaApplication.from(context.applicationContext).container.recordingManager
                val result = manager.scheduleRecording(request)
                submitButton.isEnabled = true
                submitButton.text = context.getString(R.string.dialog_schedule_recording_submit)
                result.fold(
                    onSuccess = {
                        onScheduled?.invoke()
                        Toast.makeText(
                            context,
                            R.string.dialog_schedule_recording_success,
                            Toast.LENGTH_SHORT
                        ).show()
                        dialog.dismiss()
                    },
                    onFailure = {
                        val status = manager.evaluateReady()
                        if (status != RecordingStorageAccessStatus.Ready) {
                            RecordingStorageAccessDialog.show(context, status)
                        } else {
                            Toast.makeText(context, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun updateDateTimeButtons(
        dateButton: TextView,
        timeButton: TextView,
        calendar: Calendar,
        dateFormat: SimpleDateFormat,
        timeFormat: SimpleDateFormat
    ) {
        dateButton.text = dateFormat.format(calendar.time)
        timeButton.text = timeFormat.format(calendar.time)
    }

    private fun setupDurationSpinner(
        context: Context,
        spinner: Spinner,
        items: List<String>
    ) {
        val adapter = ArrayAdapter(context, R.layout.spinner_item_schedule_duration, items)
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item_schedule_duration)
        spinner.adapter = adapter
        spinner.setPopupBackgroundDrawable(
            AppCompatResources.getDrawable(context, R.drawable.spinner_dropdown_background)
        )
        spinner.setBackgroundResource(android.R.color.transparent)
    }

    private fun styleDayButton(button: TextView, selected: Boolean) {
        button.setBackgroundResource(
            if (selected) R.drawable.bg_schedule_day_circle_selected
            else R.drawable.bg_schedule_day_circle
        )
        button.setTextColor(
            button.context.getColor(
                if (selected) R.color.clr_primary else R.color.text_light
            )
        )
    }
}
