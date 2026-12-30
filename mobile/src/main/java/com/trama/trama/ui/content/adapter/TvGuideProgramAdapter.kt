package com.trama.trama.ui.content.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.recording.ProgramRecordingIconState
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TvGuideProgramAdapter(
    private val channel: TvChannel,
    private val reminderManager: ReminderManager,
    private val onWatchLive: () -> Unit,
    private val onWatchCatchup: (TvProgram) -> Unit,
    private val onAddToMyList: (TvProgram) -> Unit,
    private val onToggleReminder: (TvProgram, Boolean) -> Unit,
    private val onToggleRecording: (TvProgram, ProgramRecordingIconState) -> Unit,
    private val onScheduleRecording: (TvProgram) -> Unit
) : ListAdapter<TvGuideProgramAdapter.ListItem, RecyclerView.ViewHolder>(DiffCallback) {

    sealed class ListItem {
        data class DayHeader(val label: String, val dayKey: Long) : ListItem()
        data class Program(val data: ProgramItem) : ListItem()
    }

    data class ProgramItem(
        val program: TvProgram,
        val isCurrent: Boolean
    )

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    /** Identidad (startTime) del programa expandido, NO su posición -- la posición cambia cuando
     *  la lista crece (p. ej. al llegar el histórico completo por debajo de la ventana corta
     *  inicial, ver TvGuideDialogHelper) y un índice guardado de antes de ese cambio pasaría a
     *  apuntar a un programa distinto: eso hacía que, justo al llegar el histórico, se expandiera
     *  de golpe (o pareciera "saltar") una fila que no era la que el usuario había tocado. */
    private var expandedProgramKey: Long? = null
    private var myListStates: Map<Long, Boolean> = emptyMap()
    private var reminderStates: Map<Long, Boolean> = emptyMap()
    private var recordingIconStates: Map<Long, ProgramRecordingIconState> = emptyMap()

    private val canWatchLive = !channel.streamUrl.isNullOrBlank()
    private val canWatchCatchup = channel.hasCatchup && canWatchLive

    private fun isCatchupProgramAvailable(program: TvProgram): Boolean {
        if (!canWatchCatchup || program.endTime > System.currentTimeMillis()) return false
        if (channel.catchupArchiveStartMs <= 0L) return true
        return CatchupArchiveWindow.isProgramInArchive(program, channel.catchupArchiveStartMs)
    }

    fun setMyListStates(states: Map<Long, Boolean>) {
        myListStates = states
        notifyProgramItemsChanged()
    }

    fun updateMyListState(program: TvProgram, isActive: Boolean) {
        myListStates = myListStates + (program.startTime to isActive)
        val index = indexOfProgram(program.startTime)
        if (index >= 0) notifyItemChanged(index)
    }

    fun setReminderStates(states: Map<Long, Boolean>) {
        reminderStates = states
        notifyProgramItemsChanged()
    }

    fun updateReminderState(program: TvProgram, isActive: Boolean) {
        reminderStates = reminderStates + (program.startTime to isActive)
        val index = indexOfProgram(program.startTime)
        if (index >= 0) notifyItemChanged(index)
    }

    fun setRecordingIconStates(states: Map<Long, ProgramRecordingIconState>) {
        recordingIconStates = states
        notifyProgramItemsChanged()
    }

    fun updateRecordingIconState(program: TvProgram, state: ProgramRecordingIconState) {
        recordingIconStates = recordingIconStates + (program.startTime to state)
        val index = indexOfProgram(program.startTime)
        if (index >= 0) notifyItemChanged(index)
    }

    fun setInitialExpanded(listIndex: Int) {
        if (listIndex !in 0 until itemCount) return
        expandedProgramKey = (getItem(listIndex) as? ListItem.Program)?.data?.program?.startTime
    }

    private fun indexOfProgram(startTime: Long): Int {
        return currentList.indexOfFirst { item ->
            item is ListItem.Program && item.data.program.startTime == startTime
        }
    }

    class DayHeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val label: TextView = view.findViewById(R.id.tvProgramDayHeader)
    }

    class ProgramViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val programCard: View = view.findViewById(R.id.programCard)
        val programHeader: View = view.findViewById(R.id.programHeader)
        val programStartTime: TextView = view.findViewById(R.id.programStartTime)
        val programCategory: TextView = view.findViewById(R.id.programCategory)
        val programTitle: TextView = view.findViewById(R.id.programTitle)
        val watchLiveLabel: TextView = view.findViewById(R.id.watchLiveLabel)
        val programSubtitle: TextView = view.findViewById(R.id.programSubtitle)
        val currentProgramIcon: ImageView = view.findViewById(R.id.currentProgramIcon)
        val btnCatchupProgram: ImageButton = view.findViewById(R.id.btnCatchupProgram)
        val btnExpandProgram: ImageButton = view.findViewById(R.id.btnExpandProgram)
        val accordionContent: View = view.findViewById(R.id.accordionContent)
        val programDescription: TextView = view.findViewById(R.id.programDescription)
        val programActions: View = view.findViewById(R.id.programActions)
        val btnScheduleRecording: ImageButton = view.findViewById(R.id.btnScheduleRecording)
        val btnRecordProgram: ImageButton = view.findViewById(R.id.btnRecordProgram)
        val btnAddToMyList: ImageButton = view.findViewById(R.id.btnAddToMyList)
        val btnSetReminder: ImageButton = view.findViewById(R.id.btnSetReminder)
        val btnWatchLive: Button = view.findViewById(R.id.btnWatchLive)
        val progressSection: View = view.findViewById(R.id.progressSection)
        val progressStartTime: TextView = view.findViewById(R.id.progressStartTime)
        val progressEndTime: TextView = view.findViewById(R.id.progressEndTime)
        val programProgress: ProgressBar = view.findViewById(R.id.programProgress)
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is ListItem.DayHeader -> VIEW_TYPE_DAY_HEADER
            is ListItem.Program -> VIEW_TYPE_PROGRAM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_DAY_HEADER -> DayHeaderViewHolder(
                inflater.inflate(R.layout.item_tv_guide_program_day_header, parent, false)
            )
            else -> ProgramViewHolder(
                inflater.inflate(R.layout.item_tv_guide_program, parent, false)
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ListItem.DayHeader -> bindDayHeader(holder as DayHeaderViewHolder, item)
            is ListItem.Program -> bindProgram(holder as ProgramViewHolder, item.data)
        }
    }

    private fun bindDayHeader(holder: DayHeaderViewHolder, item: ListItem.DayHeader) {
        holder.label.text = item.label
    }

    private fun bindProgram(holder: ProgramViewHolder, item: ProgramItem) {
        val program = item.program
        val context = holder.itemView.context
        val isExpanded = program.startTime == expandedProgramKey
        val isFutureProgram = program.startTime > System.currentTimeMillis()
        val isCatchupAvailable = isCatchupProgramAvailable(program)
        val isRecordableProgram = program.endTime > System.currentTimeMillis()
        val isInMyList = myListStates[program.startTime] == true
        val isReminderActive = reminderStates[program.startTime] == true
        val recordingIconState = recordingIconStates[program.startTime] ?: ProgramRecordingIconState.NONE

        holder.programStartTime.text = timeFormat.format(Date(program.startTime))
        holder.programTitle.text = program.name

        val category = program.category?.trim().orEmpty()
        if (category.isNotEmpty()) {
            holder.programCategory.visibility = View.VISIBLE
            holder.programCategory.text = category.uppercase(Locale.getDefault())
        } else {
            holder.programCategory.visibility = View.GONE
        }

        val subtitle = program.description?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        if (subtitle.isNotEmpty() && subtitle != program.name) {
            holder.programSubtitle.visibility = View.VISIBLE
            holder.programSubtitle.text = subtitle
        } else {
            holder.programSubtitle.visibility = View.GONE
        }

        holder.programDescription.text = program.description?.trim()?.takeIf { it.isNotEmpty() }
            ?: context.getString(R.string.tv_no_description)

        if (item.isCurrent) {
            holder.programCard.setBackgroundResource(R.drawable.program_current_highlight)
            holder.watchLiveLabel.visibility = View.VISIBLE
            holder.currentProgramIcon.visibility = View.VISIBLE
            holder.btnCatchupProgram.visibility = View.GONE
            holder.progressSection.visibility = View.VISIBLE
            holder.progressStartTime.text = timeFormat.format(Date(program.startTime))
            holder.progressEndTime.text = timeFormat.format(Date(program.endTime))

            val duration = program.endTime - program.startTime
            if (duration > 0) {
                val progress = ((System.currentTimeMillis() - program.startTime).toFloat() / duration * 100)
                    .toInt()
                    .coerceIn(0, 100)
                holder.programProgress.setProgress(progress, false)
            } else {
                holder.programProgress.setProgress(0, false)
            }
        } else {
            holder.programCard.setBackgroundResource(R.drawable.bg_tv_guide_program_card)
            holder.watchLiveLabel.visibility = View.GONE
            holder.currentProgramIcon.visibility = View.GONE
            holder.btnCatchupProgram.visibility =
                if (isCatchupAvailable) View.VISIBLE else View.GONE
            holder.progressSection.visibility = View.GONE
        }

        bindAccordionState(
            holder,
            item.isCurrent,
            isExpanded,
            isFutureProgram,
            isRecordableProgram,
            isInMyList,
            isReminderActive,
            recordingIconState
        )

        val toggleExpansion = {
            toggleExpansion(holder.bindingAdapterPosition)
        }
        holder.programHeader.setOnClickListener { toggleExpansion() }
        holder.btnExpandProgram.setOnClickListener { toggleExpansion() }

        holder.btnWatchLive.setOnClickListener { onWatchLive() }
        holder.btnCatchupProgram.setOnClickListener { onWatchCatchup(program) }
        holder.btnAddToMyList.setOnClickListener { onAddToMyList(program) }
        holder.btnSetReminder.setOnClickListener {
            onToggleReminder(program, isReminderActive)
        }
        holder.btnRecordProgram.setOnClickListener {
            onToggleRecording(program, recordingIconState)
        }
        holder.btnScheduleRecording.setOnClickListener {
            onScheduleRecording(program)
        }
    }

    private fun bindAccordionState(
        holder: ProgramViewHolder,
        isCurrent: Boolean,
        isExpanded: Boolean,
        isFutureProgram: Boolean,
        isRecordableProgram: Boolean,
        isInMyList: Boolean,
        isReminderActive: Boolean,
        recordingIconState: ProgramRecordingIconState
    ) {
        holder.accordionContent.visibility = if (isExpanded) View.VISIBLE else View.GONE
        holder.btnExpandProgram.setImageResource(
            if (isExpanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down
        )

        holder.programActions.visibility = if (isExpanded) View.VISIBLE else View.GONE
        holder.btnAddToMyList.setImageResource(
            if (isInMyList) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark
        )
        holder.btnRecordProgram.visibility =
            if (isExpanded && isRecordableProgram) View.VISIBLE else View.GONE
        holder.btnScheduleRecording.visibility =
            if (isExpanded && isRecordableProgram) View.VISIBLE else View.GONE
        holder.btnRecordProgram.setImageResource(recordingIconDrawable(recordingIconState))
        holder.btnSetReminder.visibility = if (isExpanded && isFutureProgram) View.VISIBLE else View.GONE
        holder.btnSetReminder.setImageResource(reminderManager.reminderIcon(isReminderActive))

        val showWatchButton = isExpanded && isCurrent && canWatchLive
        holder.btnWatchLive.visibility = if (showWatchButton) View.VISIBLE else View.GONE
    }

    private fun recordingIconDrawable(state: ProgramRecordingIconState): Int = when (state) {
        ProgramRecordingIconState.RECORDING -> R.drawable.ic_record_red_fill
        ProgramRecordingIconState.SCHEDULED -> R.drawable.ic_record_fill
        ProgramRecordingIconState.NONE -> R.drawable.ic_record
    }

    private fun toggleExpansion(position: Int) {
        if (position == RecyclerView.NO_POSITION) return
        val item = getItem(position) as? ListItem.Program ?: return

        val previousKey = expandedProgramKey
        val key = item.data.program.startTime
        expandedProgramKey = if (previousKey == key) null else key

        // La fila anterior puede no estar en `position` (identidad, no índice): se busca por clave.
        previousKey?.let { indexOfProgram(it) }?.takeIf { it >= 0 }?.let { notifyItemChanged(it) }
        notifyItemChanged(position)
    }

    private fun notifyProgramItemsChanged() {
        currentList.forEachIndexed { index, item ->
            if (item is ListItem.Program) notifyItemChanged(index)
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<ListItem>() {
        override fun areItemsTheSame(oldItem: ListItem, newItem: ListItem): Boolean {
            return when (oldItem) {
                is ListItem.DayHeader -> newItem is ListItem.DayHeader && oldItem.dayKey == newItem.dayKey
                is ListItem.Program -> newItem is ListItem.Program &&
                    oldItem.data.program.startTime == newItem.data.program.startTime
            }
        }

        override fun areContentsTheSame(oldItem: ListItem, newItem: ListItem): Boolean =
            oldItem == newItem
    }

    companion object {
        private const val VIEW_TYPE_DAY_HEADER = 0
        private const val VIEW_TYPE_PROGRAM = 1
    }
}
