package com.trama.trama.ui.androidtv.epg

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Rect
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.core.di.AppContainer
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.recording.ProgramRecordingIconState
import com.trama.trama.recording.RecordingStorageAccessDialog
import com.trama.trama.recording.RecordingStorageAccessStatus
import com.trama.trama.recording.buildProgramScheduleRequest
import com.trama.trama.recording.toRecordingTarget
import com.trama.trama.ui.androidtv.epg.render.EpgCanvasView
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.launch

/**
 * Menú de acciones de un programa futuro, anclado sobre su celda en la guía TV: mismas 4 opciones
 * y misma lógica que la versión móvil (`ui/content/TvGuideDialogHelper.kt`, líneas 210-330),
 * reutilizando sus mismos managers/repositorios -- solo cambia la presentación (popup anclado, no
 * diálogo modal a pantalla completa). "Recordar"/"Grabar"/"Añadir a mi lista" son toggles: el
 * icono de cada fila refleja el estado real (consultado antes de mostrar el menú) y cambia in-situ
 * al pulsar, sin cerrar el popup -- igual que en móvil. "Programar grabación" cierra este popup y
 * abre [EpgScheduleRecordingMenu], la versión TV (no el diálogo de móvil, que no se toca); ese
 * panel resuelve BACK dentro de su propia ventana (raíz [EpgPopupRootLayout]).
 */
object EpgProgramActionsMenu {

    // Sin parent real: es el contenido de un PopupWindow que todavía no existe cuando se infla.
    @SuppressLint("InflateParams")
    suspend fun show(
        activity: Activity,
        lifecycleOwner: LifecycleOwner,
        anchor: View,
        anchorRect: Rect,
        channel: TvChannel,
        program: TvProgram,
        container: AppContainer,
        recordingOnly: Boolean = false
    ) {
        val reminderManager = container.reminderManager
        val recordingManager = container.recordingManager
        val myListRepository = container.myListRepository
        val configRepository = container.configRepository

        val reminderTarget = ReminderManager.Target.ProgramReminder(channel, program)
        var isReminderActive = runCatching { reminderManager.isActive(reminderTarget) }.getOrDefault(false)
        var isInMyList = runCatching { myListRepository.isTvProgramInList(channel, program) }.getOrDefault(false)
        var recordingState = runCatching {
            recordingManager.loadProgramRecordingIconStates(channel.id, listOf(program.startTime))[program.startTime]
        }.getOrNull() ?: ProgramRecordingIconState.NONE

        val content = LayoutInflater.from(activity).inflate(R.layout.popup_epg_program_menu, null)
        val reminderRow = content.findViewById<TextView>(R.id.epgMenuReminder)
        val recordRow = content.findViewById<TextView>(R.id.epgMenuRecord)
        val scheduleRow = content.findViewById<TextView>(R.id.epgMenuScheduleRecording)
        val myListRow = content.findViewById<TextView>(R.id.epgMenuMyList)

        fun updateReminderIcon() {
            reminderRow.setCompoundDrawablesRelativeWithIntrinsicBounds(reminderManager.reminderIcon(isReminderActive), 0, 0, 0)
        }
        fun updateMyListIcon() {
            myListRow.setCompoundDrawablesRelativeWithIntrinsicBounds(
                if (isInMyList) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark, 0, 0, 0
            )
        }
        fun updateRecordIcon() {
            val res = when (recordingState) {
                ProgramRecordingIconState.RECORDING -> R.drawable.ic_record_red_fill
                ProgramRecordingIconState.SCHEDULED -> R.drawable.ic_record_fill
                ProgramRecordingIconState.NONE -> R.drawable.ic_record
            }
            recordRow.setCompoundDrawablesRelativeWithIntrinsicBounds(res, 0, 0, 0)
        }
        updateReminderIcon()
        updateMyListIcon()
        updateRecordIcon()
        // Modo "solo grabación" (doble OK sobre un programa en emisión/pasado): únicamente
        // "grabación" y "grabación personalizada".
        if (recordingOnly) {
            reminderRow.visibility = View.GONE
            myListRow.visibility = View.GONE
        }

        // El fondo (gris azulado, sin borde) va en el propio PopupWindow, no en el root del layout:
        // así su `elevation` proyecta una sombra real sobre ese contorno redondeado, en vez de un
        // borde de color.
        val popup = PopupWindow(content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ContextCompat.getDrawable(activity, R.drawable.epg_day_popup_background))
            elevation = 8f * activity.resources.displayMetrics.density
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

        activate(reminderRow) {
            lifecycleOwner.lifecycleScope.launch {
                val active = runCatching { reminderManager.toggle(reminderTarget) }.getOrNull() ?: return@launch
                isReminderActive = active
                updateReminderIcon()
                val messageRes = if (active) reminderManager.activatedMessageRes() else reminderManager.deactivatedMessageRes()
                Toast.makeText(activity, messageRes, Toast.LENGTH_SHORT).show()
            }
        }

        activate(myListRow) {
            lifecycleOwner.lifecycleScope.launch {
                val active = runCatching { myListRepository.toggleTvProgram(channel, program) }.getOrNull() ?: return@launch
                isInMyList = active
                updateMyListIcon()
                val messageRes = if (active) R.string.tv_program_added_to_list else R.string.tv_program_removed_from_list
                Toast.makeText(activity, messageRes, Toast.LENGTH_SHORT).show()
            }
        }

        activate(recordRow) {
            val target = channel.toRecordingTarget(program)
            if (target == null) {
                Toast.makeText(activity, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                return@activate
            }
            lifecycleOwner.lifecycleScope.launch {
                val status = recordingManager.evaluateReady()
                if (status != RecordingStorageAccessStatus.Ready) {
                    RecordingStorageAccessDialog.show(activity, status)
                    return@launch
                }
                recordingManager.toggleQuickProgramRecording(
                    target = target,
                    programStartTime = program.startTime,
                    programEndTime = program.endTime,
                    isCurrentlyActive = recordingState.isActive,
                    programName = program.name
                ).fold(
                    onSuccess = { active ->
                        recordingState = if (active) ProgramRecordingIconState.SCHEDULED else ProgramRecordingIconState.NONE
                        updateRecordIcon()
                        val messageRes = if (active) R.string.tv_recording_scheduled else R.string.tv_recording_cancelled
                        Toast.makeText(activity, messageRes, Toast.LENGTH_SHORT).show()
                    },
                    onFailure = { Toast.makeText(activity, R.string.tv_recording_error, Toast.LENGTH_SHORT).show() }
                )
            }
        }

        activate(scheduleRow) {
            val target = channel.toRecordingTarget(program)
            if (target == null) {
                Toast.makeText(activity, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                return@activate
            }
            popup.dismiss()
            lifecycleOwner.lifecycleScope.launch {
                val config = configRepository.currentConfig()
                val request = buildProgramScheduleRequest(channel, program, config, target)
                EpgScheduleRecordingMenu.show(
                    activity = activity,
                    lifecycleOwner = lifecycleOwner,
                    anchor = anchor,
                    recordingManager = recordingManager,
                    baseRequest = request,
                    channelName = channel.name
                )
            }
        }

        // Posición: encima y ligeramente a la izquierda de la celda del programa (coordenadas de
        // pantalla del Canvas + el rect que ya calcula EpgCanvasView.selectedProgramScreenRect()).
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popupHeight = content.measuredHeight
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val density = activity.resources.displayMetrics.density
        val gapPx = (8 * density).toInt()
        val leftOffsetPx = (24 * density).toInt()
        // Mínimo: inicio de la zona de programas (+ margen), para no tapar el menú lateral ni los
        // logos cuando la celda empieza fuera de la vista por la izquierda.
        val minX = loc[0] + ((anchor as? EpgCanvasView)?.programAreaLeftPx() ?: 0) + gapPx
        val x = (loc[0] + anchorRect.left - leftOffsetPx).coerceAtLeast(minX)
        val y = (loc[1] + anchorRect.top - popupHeight - gapPx).coerceAtLeast(0)
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        (if (recordingOnly) recordRow else reminderRow).requestFocus()
    }
}
