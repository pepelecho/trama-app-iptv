package com.trama.trama.ui.content

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.recording.ProgramRecordingIconState
import com.trama.trama.recording.RecordingStorageAccessDialog
import com.trama.trama.recording.RecordingStorageAccessStatus
import com.trama.trama.recording.ScheduleRecordingDialog
import com.trama.trama.recording.buildProgramScheduleDefaults
import com.trama.trama.recording.toRecordingTarget
import com.trama.trama.ui.content.adapter.TvGuideProgramAdapter
import com.trama.trama.ui.content.model.LiveProgramRefreshScheduler
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.content.model.TvProgramSchedule
import com.trama.trama.ui.player.CatchupPlaybackLauncher
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TvGuideDialogHelper {

    private fun timeFormat() = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun show(
        context: Context,
        channel: TvChannel,
        lifecycleOwner: LifecycleOwner? = null,
        siblingChannels: List<TvChannel> = emptyList(),
        /** Historial completo retenido en disco para este canal (según los días configurados por
         *  fuente EPG en Opciones), pedido bajo demanda al abrir el diálogo -- `channel.programs`
         *  solo trae la ventana corta "ayer → pasado mañana" que ya usa la fila de la guía. */
        loadFullHistory: (suspend () -> List<TvProgram>)? = null,
        /** Categoría actualmente seleccionada en la pantalla "TV" que abrió este diálogo (ver
         *  [PlayerActivity.applyInitialGuideCategory]) -- [siblingChannels] ya es la página
         *  cargada de esa categoría, así que el reproductor arranca con ella como scope real. */
        categoryId: String? = null
    ): Dialog {
        val dialog = Dialog(context, R.style.Theme_Trama_Dialog)
        val dialogRoot = FrameLayout(context)
        val contentView = LayoutInflater.from(context).inflate(R.layout.dialog_tv_guide, dialogRoot, false)
        dialog.setContentView(contentView)

        val currentTimePill: TextView = contentView.findViewById(R.id.currentTimePill)
        val channelHeader: View = contentView.findViewById(R.id.channelHeader)
        val channelNameLabel: TextView = contentView.findViewById(R.id.channelNameLabel)
        val channelLogo: ImageView = contentView.findViewById(R.id.channelLogo)
        val programList: RecyclerView = contentView.findViewById(R.id.programList)
        val noEpgContainer: View = contentView.findViewById(R.id.noEpgContainer)
        val noEpgChannelLogo: ImageView = contentView.findViewById(R.id.noEpgChannelLogo)
        val noEpgChannelName: TextView = contentView.findViewById(R.id.noEpgChannelName)
        val btnWatchNow: Button = contentView.findViewById(R.id.btnWatchNow)
        val btnCloseDialog: ImageButton = contentView.findViewById(R.id.btnCloseDialog)
        val btnLoadAllPrograms: TextView = contentView.findViewById(R.id.btnLoadAllPrograms)

        btnCloseDialog.setOnClickListener { dialog.dismiss() }

        currentTimePill.text = timeFormat().format(Date())

        val watchAction = {
            launchPlayback(context, channel, siblingChannels, categoryId)
            dialog.dismiss()
        }
        btnWatchNow.setOnClickListener { watchAction() }

        if (channel.programs.isNotEmpty()) {
            channelHeader.visibility = View.VISIBLE
            noEpgContainer.visibility = View.GONE
            programList.visibility = View.VISIBLE
            bindChannelHeader(context, channelLogo, channelNameLabel, channel)
            bindProgramList(
                context,
                channel,
                programList,
                btnLoadAllPrograms,
                watchAction,
                lifecycleOwner,
                dialog,
                loadFullHistory
            )
        } else {
            channelHeader.visibility = View.GONE
            programList.visibility = View.GONE
            noEpgContainer.visibility = View.VISIBLE
            bindNoEpgContent(context, noEpgChannelLogo, noEpgChannelName, channel)
        }

        val metrics = context.resources.displayMetrics
        dialog.window?.apply {
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            setLayout(
                (metrics.widthPixels * 0.92).toInt(),
                (metrics.heightPixels * 0.85).toInt()
            )
        }

        dialog.show()
        return dialog
    }

    private fun bindProgramList(
        context: Context,
        channel: TvChannel,
        programList: RecyclerView,
        btnLoadAllPrograms: TextView,
        onWatchLive: () -> Unit,
        lifecycleOwner: LifecycleOwner?,
        dialog: Dialog,
        loadFullHistory: (suspend () -> List<TvProgram>)?
    ) {
        // Arranca con la ventana corta que ya trae `channel` (instantáneo, sin esperar a Room);
        // si hay [loadFullHistory], se AMPLÍA en segundo plano con el histórico completo retenido
        // en disco en cuanto llega -- solo lo que hay detrás de "Ver toda la programación", nunca
        // lo que ya se ve (ver más abajo).
        var allPrograms = channel.programs.sortedBy { it.startTime }
        var visiblePrograms = TvGuideProgramSchedule.initialVisiblePrograms(allPrograms)
        val adapterRef = arrayOf<TvGuideProgramAdapter?>(null)

        val adapter = createProgramAdapter(context, channel, onWatchLive, lifecycleOwner, adapterRef)
        adapterRef[0] = adapter
        programList.layoutManager = LinearLayoutManager(context)
        programList.adapter = adapter
        // Sin animador: cuando llega el histórico completo (ver más abajo) la lista pasa de la
        // ventana corta a docenas de filas de golpe -- el DefaultItemAnimator intentaba animar esa
        // inserción masiva A LA VEZ que el scroll explícito a la posición del programa actual, lo
        // que se veía como un "salto" errático de las filas al abrir el diálogo.
        programList.itemAnimator = null

        fun refreshList(resetSelection: Boolean = true) {
            submitProgramList(context, channel, programList, visiblePrograms, lifecycleOwner, adapter, resetSelection)
            val hasMore = TvGuideProgramSchedule.hasMoreCachedPrograms(allPrograms, visiblePrograms)
            btnLoadAllPrograms.visibility = if (hasMore) View.VISIBLE else View.GONE
            if (hasMore) {
                btnLoadAllPrograms.text = context.getString(
                    R.string.tv_load_all_cached_programs_count,
                    allPrograms.size - visiblePrograms.size
                )
            }
        }

        btnLoadAllPrograms.setOnClickListener {
            visiblePrograms = allPrograms
            refreshList()
        }

        refreshList()

        if (lifecycleOwner != null && loadFullHistory != null) {
            lifecycleOwner.lifecycleScope.launch {
                val history = runCatching { loadFullHistory() }.getOrNull()
                    ?.sortedBy { it.startTime }
                    .orEmpty()
                if (history.isEmpty()) return@launch
                // `channel.programs` (la ventana corta con la que arrancó este diálogo) se calculó
                // en el momento en que se enriqueció la fila de la guía -- con la app abierta un
                // rato, o justo al cruzar la medianoche ("hoy" cambia), esa ventana queda OBSOLETA:
                // ya no cubre el día en curso, y solo sobrevive en ella el programa que estaba en
                // antena entonces (de ahí "solo veo el programa actual"). [loadFullHistory] es una
                // consulta a Room SIN ventana de tiempo, siempre fresca -- se usa para recalcular
                // TANTO los 2 días iniciales como lo que queda detrás del botón, nunca solo lo
                // segundo, para no quedarse con una vista inicial obsoleta.
                allPrograms = history
                visiblePrograms = TvGuideProgramSchedule.initialVisiblePrograms(history)
                refreshList(resetSelection = true)
            }
        }

        // Recalcula qué programa está en antena en el instante exacto en que cambia (no a
        // intervalo fijo -- eso tenía el mismo problema que el slider de Inicio: el retraso
        // dependía de en qué momento se abría la guía, ver LiveProgramRefreshScheduler), y sin
        // volver a hacer scroll ni cerrar el acordeón que el usuario haya abierto -- eso solo
        // debe pasar en la carga inicial / "cargar todos".
        lateinit var liveRefresher: LiveProgramRefreshScheduler

        fun scheduleNextGuideBoundary() {
            val now = System.currentTimeMillis()
            val boundary = TvProgramSchedule.programAt(allPrograms, now)?.endTime
                ?: TvProgramSchedule.nextProgramAfter(allPrograms, now)?.startTime
            if (boundary != null) liveRefresher.schedule(boundary)
        }

        liveRefresher = LiveProgramRefreshScheduler {
            refreshList(resetSelection = false)
            scheduleNextGuideBoundary()
        }
        scheduleNextGuideBoundary()
        dialog.setOnDismissListener { liveRefresher.cancel() }
    }

    private fun createProgramAdapter(
        context: Context,
        channel: TvChannel,
        onWatchLive: () -> Unit,
        lifecycleOwner: LifecycleOwner?,
        adapterRef: Array<TvGuideProgramAdapter?>
    ): TvGuideProgramAdapter {
        val myListRepository = TramaApplication.from(context.applicationContext).container.myListRepository
        val reminderManager = TramaApplication.from(context.applicationContext).container.reminderManager
        val recordingManager = TramaApplication.from(context.applicationContext).container.recordingManager
        val configRepository = TramaApplication.from(context.applicationContext).container.configRepository
        val scope = lifecycleOwner?.lifecycleScope

        return TvGuideProgramAdapter(
            channel = channel,
            reminderManager = reminderManager,
            onWatchLive = onWatchLive,
            onWatchCatchup = { program ->
                scope?.launch {
                    CatchupPlaybackLauncher.launch(context, channel, program)
                } ?: Toast.makeText(context, R.string.player_catchup_unavailable, Toast.LENGTH_SHORT).show()
            },
            onAddToMyList = { program ->
                scope?.launch {
                    val isInList = myListRepository.toggleTvProgram(channel, program)
                    adapterRef[0]?.updateMyListState(program, isInList)
                    val message = if (isInList) {
                        R.string.tv_program_added_to_list
                    } else {
                        R.string.tv_program_removed_from_list
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                } ?: Toast.makeText(context, R.string.tv_program_added_to_list, Toast.LENGTH_SHORT).show()
            },
            onToggleReminder = { program, _ ->
                scope?.launch {
                    val target = ReminderManager.Target.ProgramReminder(channel, program)
                    val isActive = reminderManager.toggle(target)
                    adapterRef[0]?.updateReminderState(program, isActive)
                    val messageRes = if (isActive) {
                        reminderManager.activatedMessageRes()
                    } else {
                        reminderManager.deactivatedMessageRes()
                    }
                    Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show()
                }
            },
            onToggleRecording = { program, currentState ->
                val target = channel.toRecordingTarget(program)
                if (target == null) {
                    Toast.makeText(context, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                    return@TvGuideProgramAdapter
                }
                val optimisticState = if (currentState.isActive) {
                    ProgramRecordingIconState.NONE
                } else {
                    ProgramRecordingIconState.SCHEDULED
                }
                adapterRef[0]?.updateRecordingIconState(program, optimisticState)
                val messageRes = if (currentState.isActive) {
                    R.string.tv_recording_cancelled
                } else {
                    R.string.tv_recording_scheduled
                }
                Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show()
                scope?.launch {
                    val status = recordingManager.evaluateReady()
                    if (status != RecordingStorageAccessStatus.Ready) {
                        adapterRef[0]?.updateRecordingIconState(program, currentState)
                        RecordingStorageAccessDialog.show(context, status)
                        return@launch
                    }
                    recordingManager.toggleQuickProgramRecording(
                        target = target,
                        programStartTime = program.startTime,
                        programEndTime = program.endTime,
                        isCurrentlyActive = currentState.isActive,
                        programName = program.name
                    ).fold(
                        onSuccess = { active ->
                            val resolvedState = if (active) {
                                ProgramRecordingIconState.SCHEDULED
                            } else {
                                ProgramRecordingIconState.NONE
                            }
                            adapterRef[0]?.updateRecordingIconState(program, resolvedState)
                        },
                        onFailure = {
                            adapterRef[0]?.updateRecordingIconState(program, currentState)
                            Toast.makeText(context, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                        }
                    )
                } ?: run {
                    adapterRef[0]?.updateRecordingIconState(program, currentState)
                    Toast.makeText(context, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                }
            },
            onScheduleRecording = { program ->
                val target = channel.toRecordingTarget(program)
                if (target == null || lifecycleOwner == null) {
                    Toast.makeText(context, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                    return@TvGuideProgramAdapter
                }
                scope?.launch {
                    val status = recordingManager.evaluateReady()
                    if (status != RecordingStorageAccessStatus.Ready) {
                        RecordingStorageAccessDialog.show(context, status)
                        return@launch
                    }
                    val config = configRepository.currentConfig()
                    val defaults = buildProgramScheduleDefaults(channel, program, config)
                    ScheduleRecordingDialog.show(
                        context = context,
                        lifecycleOwner = lifecycleOwner,
                        target = target,
                        defaults = defaults
                    )
                }
            }
        )
    }

    private fun submitProgramList(
        context: Context,
        channel: TvChannel,
        programList: RecyclerView,
        programs: List<TvProgram>,
        lifecycleOwner: LifecycleOwner?,
        adapter: TvGuideProgramAdapter,
        resetSelection: Boolean = true
    ) {
        val scope = lifecycleOwner?.lifecycleScope
        val listItems = TvGuideProgramSchedule.buildListItems(context, programs)

        // El refresco periódico (resetSelection=false) solo necesita refrescar qué programa está
        // marcado "en antena" -- volver a pedir mis-listas/recordatorios/grabaciones cada vez que
        // pasa el timer es trabajo de IO innecesario para algo que no cambia por el paso del tiempo.
        if (resetSelection) {
            scope?.launch {
                val myListRepository = TramaApplication.from(context.applicationContext).container.myListRepository
                val reminderManager = TramaApplication.from(context.applicationContext).container.reminderManager
                val recordingManager = TramaApplication.from(context.applicationContext).container.recordingManager
                val myListStates = programs.associate { program ->
                    program.startTime to myListRepository.isTvProgramInList(channel, program)
                }
                val reminderStates = reminderManager.loadTvReminderStates(channel, programs)
                val recordingStates = recordingManager.loadProgramRecordingIconStates(
                    channelId = channel.id,
                    programStartTimes = programs.map { it.startTime }
                )
                adapter.setMyListStates(myListStates)
                adapter.setReminderStates(reminderStates)
                adapter.setRecordingIconStates(recordingStates)
            }
        }

        adapter.submitList(listItems) {
            if (!resetSelection) return@submitList
            val scrollIndex = TvGuideProgramSchedule.scrollTargetIndex(listItems)
            val currentIndex = TvGuideProgramSchedule.indexOfCurrentProgram(listItems)
            if (currentIndex >= 0) {
                adapter.setInitialExpanded(currentIndex)
                adapter.notifyItemChanged(currentIndex)
            }
            scrollProgramListToIndex(programList, scrollIndex)
        }
    }

    private fun scrollProgramListToIndex(
        programList: RecyclerView,
        index: Int,
        attempt: Int = 0
    ) {
        if (index < 0) return
        programList.post {
            val layoutManager = programList.layoutManager as? LinearLayoutManager ?: return@post
            val listHeight = programList.height
            val itemView = layoutManager.findViewByPosition(index)
            if (itemView != null && itemView.height > 0 && listHeight > 0) {
                val offset = ((listHeight - itemView.height) / 2).coerceAtLeast(0)
                layoutManager.scrollToPositionWithOffset(index, offset)
            } else if (attempt < 5) {
                scrollProgramListToIndex(programList, index, attempt + 1)
            } else if (listHeight > 0) {
                layoutManager.scrollToPositionWithOffset(index, listHeight / 4)
            }
        }
    }

    private fun bindChannelHeader(
        context: Context,
        logoView: ImageView,
        nameView: TextView,
        channel: TvChannel
    ) {
        nameView.text = channel.name
        bindChannelLogo(context, logoView, channel.logoUrl)
    }

    private fun bindNoEpgContent(
        context: Context,
        logoView: ImageView,
        nameView: TextView,
        channel: TvChannel
    ) {
        nameView.text = channel.name
        bindChannelLogo(context, logoView, channel.logoUrl)
    }

    private fun bindChannelLogo(context: Context, imageView: ImageView, logoUrl: String) {
        if (logoUrl.isNotBlank()) {
            Glide.with(context)
                .load(logoUrl)
                .apply(RequestOptions().error(R.drawable.image_not_found))
                .into(imageView)
        } else {
            // Cancela cualquier carga anterior sobre esta vista (ver TvGuideAdapter).
            Glide.with(context).clear(imageView)
            imageView.setImageResource(R.drawable.image_not_found)
        }
    }

    private fun launchPlayback(
        context: Context,
        channel: TvChannel,
        siblingChannels: List<TvChannel>,
        categoryId: String? = null
    ) {
        val streamUrl = channel.streamUrl?.trim().orEmpty()
        if (streamUrl.isBlank()) {
            Toast.makeText(context, R.string.tv_playback_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val playerChannel = PlayerChannelItem.fromTvChannel(channel) ?: return
        // Sin sembrar más de un canal, el reproductor arrancaba con zapScope ALL_CHANNELS pero
        // una lista de un solo elemento: onZapChannel() se aborta si channels.size <= 1, así que
        // siguiente/anterior no hacía nada hasta que loadAllZapChannels() terminaba de recorrer
        // TODO el catálogo (varios segundos la primera vez, con playlists grandes). Sembrando aquí
        // los canales de la guía ya cargados en memoria el zapeo funciona desde el primer
        // fotograma; loadAllZapChannels() sigue sustituyendo esta lista por el catálogo completo
        // en segundo plano igual que antes.
        val seedChannels = siblingChannels.mapNotNull { PlayerChannelItem.fromTvChannel(it) }
        PlaybackLauncher.launchLive(
            context = context,
            url = streamUrl,
            title = playerChannel.title,
            channel = playerChannel
        ) {
            PlayerIntent.fromChannel(
                context = context,
                channel = playerChannel,
                channels = seedChannels,
                isLive = true,
                zapScope = ZapChannelScope.ALL_CHANNELS,
                guideCategoryId = categoryId
            )
        }
    }
}
