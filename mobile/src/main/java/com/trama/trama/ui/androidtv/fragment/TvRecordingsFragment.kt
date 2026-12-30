package com.trama.trama.ui.androidtv.fragment

import android.text.format.DateUtils
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.trama.trama.R
import com.trama.trama.databinding.FragmentTvRecordingsBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.adapter.TvScheduleRowAdapter
import com.trama.trama.ui.androidtv.navigation.TvEdgeAwareGridLayoutManager
import com.trama.trama.ui.androidtv.options.TvOptionsConfirmDialog
import com.trama.trama.ui.androidtv.sports.TvSportsFloatingMenu
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.content.RecordingDayGrouping
import com.trama.trama.ui.content.RecordingDisplayMapper
import com.trama.trama.ui.content.model.RecordingItem
import com.trama.trama.ui.androidtv.options.TvOptionsFocus
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.player.VodPlayerIntent
import kotlinx.coroutines.launch
import java.util.TimeZone

/**
 * Grabaciones en Android TV: misma lista y mismas acciones que
 * [com.trama.trama.ui.fragments.RecordingsFragment] (móvil) -- reproducir, detener la grabación en
 * curso, eliminar --, servidas por el mismo `RecordingManager.observeRecordingsForDisplay()`. En
 * móvil las acciones son botones dentro de la fila desplegada; aquí OK abre un menú flotante
 * sobre la fila, con confirmación para detener/eliminar.
 */
class TvRecordingsFragment :
    BaseFragment<FragmentTvRecordingsBinding>(FragmentTvRecordingsBinding::inflate),
    BackNavigationConsumer {

    private var adapter: TvScheduleRowAdapter? = null
    private var stopInProgress = false

    /** Todas las grabaciones, de más reciente a más antigua (la fecha de inicio manda). */
    private var allItems: List<RecordingItem> = emptyList()
    private var dayGroups: List<RecordingDayGrouping.DayGroup> = emptyList()

    /** Índice del día elegido en `dayGroups` (el carril solo tiene días, el más reciente primero). */
    private var selectedEntry = 0
    private val railViews = mutableListOf<TextView>()
    private var railDayKeys: List<Long> = emptyList()
    private val zone: TimeZone get() = TimeZone.getDefault()

    override fun initComponents() {
        val listAdapter = TvScheduleRowAdapter(onClick = ::showActions)
        adapter = listAdapter
        binding.rvRecordings.layoutManager = TvEdgeAwareGridLayoutManager(
            context = requireContext(),
            onExitLeft = ::focusSelectedEntry
        )
        binding.rvRecordings.itemAnimator = null
        binding.rvRecordings.adapter = listAdapter
        // Sin grabaciones, el mensaje es lo único enfocable: IZQUIERDA debe seguir llevando al menú.
        binding.recordingsEmpty.setOnKeyListener { _, keyCode, event ->
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) focusSelectedEntry()
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }
    }

    override fun initListeners() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                requireAppContainer().recordingManager.observeRecordingsForDisplay()
                    .collect { items -> render(items) }
            }
        }
    }

    private fun render(items: List<RecordingItem>) {
        val hadFocusInList = binding.rvRecordings.hasFocus()
        val keepDay = dayGroups.getOrNull(selectedEntry)?.dayStartMs
        allItems = items.sortedByDescending { it.startEpochMs }
        dayGroups = RecordingDayGrouping.groupDescending(allItems.map { it.startEpochMs }, zone)
        // Si el día elegido ya no existe (se borró su última grabación), se pasa al más reciente.
        selectedEntry = keepDay?.let { key -> dayGroups.indexOfFirst { it.dayStartMs == key } }
            ?.takeIf { it >= 0 } ?: 0
        rebuildRailIfNeeded()
        showSelectedEntry(hadFocusInList)
        restoreFocusIfLost()
    }

    /**
     * Borrar una grabación (sobre todo la última) deja sin foco a la fila borrada; con el menú de
     * acciones y el diálogo de confirmación cerrándose justo en ese momento, el foco que se pedía en
     * [showSelectedEntry] se perdía y no quedaba ninguna vista enfocada: el mando ya no llegaba a
     * ninguna parte y ni siquiera ATRÁS ni IZQUIERDA devolvían al menú. Se comprueba varias veces
     * (los cierres de ventana son asíncronos) y solo actúa si NADA tiene el foco en la actividad,
     * para no quitárselo al menú si el usuario ya se movió.
     */
    private fun restoreFocusIfLost() {
        val root = bindingOrNull?.root ?: return
        // Los cierres del menú de acciones y del diálogo de confirmación son asíncronos y el
        // mensaje de "sin grabaciones" puede no estar aún maquetado cuando se pide el foco: se
        // reintenta durante un par de segundos. "Hay foco" solo cuenta si la vista enfocada sigue
        // en pantalla; `currentFocus` puede devolver la fila ya borrada (desacoplada), y entonces
        // no se pedía nada y la app se quedaba sin foco ni respuesta al mando.
        for (delayMs in longArrayOf(0L, 150L, 350L, 700L, 1200L, 2000L)) {
            root.postDelayed({
                val b = bindingOrNull ?: return@postDelayed
                val focused = activity?.currentFocus
                if (focused != null && focused.isAttachedToWindow && focused.isShown) return@postDelayed
                if (b.recordingsEmpty.isVisible) focusMenu()
                else focusFirstRow()
            }, delayMs)
        }
    }

    /** Lo que se ve en la lista: las grabaciones del día elegido. */
    private fun visibleItems(): List<RecordingItem> =
        allItems.slice(RecordingDayGrouping.rowsOfDay(dayGroups, selectedEntry))

    private fun showSelectedEntry(hadFocusInList: Boolean = false) {
        val items = visibleItems()
        adapter?.submitItems(items)
        binding.recordingsEmpty.isVisible = items.isEmpty()
        binding.rvRecordings.isVisible = items.isNotEmpty()
        syncMarkedEntry()
        // Se eliminó la última grabación con el foco dentro de la lista: que no se quede en el aire.
        if (hadFocusInList && items.isEmpty()) {
            binding.recordingsEmpty.post { bindingOrNull?.let { focusMenu() } }
        }
    }

    // ---- Carril de días ----

    private fun dayLabel(dayStartMs: Long): String =
        when (RecordingDayGrouping.relativeDay(dayStartMs, System.currentTimeMillis(), zone)) {
            RecordingDayGrouping.RelativeDay.TODAY -> getString(R.string.tv_program_day_today)
            RecordingDayGrouping.RelativeDay.YESTERDAY -> getString(R.string.tv_program_day_yesterday)
            RecordingDayGrouping.RelativeDay.TOMORROW -> getString(R.string.tv_program_day_tomorrow)
            RecordingDayGrouping.RelativeDay.DATE -> {
                // El año solo aparece si no es el actual ("26 nov" este año, "26 nov 2025" otro).
                val sameYear = java.util.Calendar.getInstance(zone).apply { timeInMillis = dayStartMs }
                    .get(java.util.Calendar.YEAR) == java.util.Calendar.getInstance(zone).get(java.util.Calendar.YEAR)
                val yearFlag = if (sameYear) DateUtils.FORMAT_NO_YEAR else DateUtils.FORMAT_SHOW_YEAR
                DateUtils.formatDateTime(
                    requireContext(),
                    dayStartMs,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or yearFlag
                )
            }
        }

    private fun rebuildRailIfNeeded() {
        val keys = dayGroups.map { it.dayStartMs }
        if (keys == railDayKeys && railViews.isNotEmpty()) return
        val rail = binding.recordingsDayRail
        val railHadFocus = rail.hasFocus()
        railDayKeys = keys
        rail.removeAllViews()
        railViews.clear()
        val inflater = LayoutInflater.from(requireContext())
        val labels = dayGroups.map { dayLabel(it.dayStartMs) }
        labels.forEachIndexed { entry, label ->
            val item = inflater.inflate(R.layout.item_tv_options_section, rail, false) as TextView
            item.tag = "recordings_day_$entry"
            item.text = label
            // Mover el cursor por el carril ya muestra ese día: no hace falta OK (petición del usuario).
            item.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) revealRailEntry(view)
                if (hasFocus && entry != selectedEntry) {
                    selectedEntry = entry
                    showSelectedEntry()
                }
            }
            item.setOnKeyListener { _, keyCode, event ->
                val handled = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                    keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                    keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    keyCode == KeyEvent.KEYCODE_ENTER
                if (!handled) return@setOnKeyListener false
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener true
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> focusMenu()
                    KeyEvent.KEYCODE_DPAD_RIGHT -> focusFirstRow()
                    else -> Unit
                }
                true
            }
            rail.addView(item)
            railViews += item
        }
        // Hueco final: con el carril más alto que la pantalla, la última entrada enfocada no debe
        // quedar pegada al borde inferior.
        rail.addView(View(requireContext()), android.widget.LinearLayout.LayoutParams(1, resources.getDimensionPixelSize(R.dimen.tv_recordings_rail_bottom_gap)))
        TvOptionsFocus.wireVerticalList(railViews)
        if (railHadFocus || !hasFocusAnywhere()) {
            railViews.getOrNull(selectedEntry)?.post { railViews.getOrNull(selectedEntry)?.requestFocus() }
        }
    }

    /** Desplaza el carril para que la entrada enfocada quede con margen, no pegada al borde de la pantalla. */
    private fun revealRailEntry(entry: View) {
        val b = bindingOrNull ?: return
        val margin = resources.getDimensionPixelSize(R.dimen.tv_recordings_rail_bottom_gap)
        val rect = android.graphics.Rect()
        entry.getDrawingRect(rect)
        b.recordingsDayRailScroll.offsetDescendantRectToMyCoords(entry, rect)
        rect.inset(0, -margin)
        b.recordingsDayRailScroll.requestChildRectangleOnScreen(b.recordingsDayRail, rect, false)
    }

    private fun hasFocusAnywhere(): Boolean = bindingOrNull?.root?.rootView?.findFocus() != null

    /** La entrada elegida del carril es la que se ve en gris cuando el foco está fuera de él. */
    private fun syncMarkedEntry() {
        railViews.forEachIndexed { index, view -> view.isSelected = index == selectedEntry }
    }

    private fun focusSelectedEntry() {
        val target = railViews.getOrNull(selectedEntry)
        when {
            target != null -> target.requestFocus()
            else -> focusMenu()
        }
    }

    private fun focusFirstRow() {
        if (binding.rvRecordings.isVisible) {
            binding.rvRecordings.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        } else {
            focusMenu()
        }
    }

    override fun canHandleBack(): Boolean =
        bindingOrNull?.let { it.rvRecordings.hasFocus() || it.recordingsEmpty.hasFocus() } == true

    override fun handleBack(): Boolean {
        if (!canHandleBack()) return false
        focusSelectedEntry()
        return true
    }

    private fun focusMenu() {
        (activity as? TvMainActivity)?.focusRailMenu()
    }

    private fun showActions(item: RecordingItem, anchor: View) {
        val recordingId = RecordingDisplayMapper.recordingIdFromKey(item.sourceKey) ?: return
        val options = buildList {
            if (item.supportsPlayback) {
                add(
                    TvSportsFloatingMenu.Option(
                        iconRes = R.drawable.ic_play_circle,
                        label = getString(R.string.recordings_play),
                        action = { playRecording(recordingId, item.titulo) }
                    )
                )
            }
            if (item.showStopRecording) {
                add(
                    TvSportsFloatingMenu.Option(
                        iconRes = R.drawable.ic_record_red_fill,
                        label = getString(R.string.recordings_stop_active),
                        action = { confirmStop(recordingId) }
                    )
                )
            }
            add(
                TvSportsFloatingMenu.Option(
                    iconRes = R.drawable.ic_minus_fill,
                    label = getString(R.string.wizard_delete),
                    action = { confirmDelete(recordingId) }
                )
            )
        }
        TvSportsFloatingMenu.show(anchor, options)
    }

    private fun playRecording(recordingId: Long, title: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            requireAppContainer().recordingManager.resolvePlaybackUrl(recordingId).fold(
                onSuccess = { url ->
                    startActivity(
                        VodPlayerIntent.create(
                            context = requireContext(),
                            videoUrl = url,
                            title = title,
                            recordingId = recordingId
                        )
                    )
                },
                onFailure = { toast(R.string.recordings_play_error) }
            )
        }
    }

    private fun confirmStop(recordingId: Long) {
        TvOptionsConfirmDialog.show(
            context = requireContext(),
            title = getString(R.string.recordings_stop_title),
            message = getString(R.string.recordings_stop_message),
            negativeLabel = getString(android.R.string.cancel),
            positiveLabel = getString(R.string.recordings_stop_title),
            onPositive = { stopRecording(recordingId) }
        )
    }

    private fun stopRecording(recordingId: Long) {
        if (stopInProgress) return
        stopInProgress = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                requireAppContainer().recordingManager.stopActiveRecording(recordingId).fold(
                    onSuccess = { toast(R.string.recordings_stopped) },
                    onFailure = { toast(R.string.tv_recording_error) }
                )
            } finally {
                stopInProgress = false
            }
        }
    }

    private fun confirmDelete(recordingId: Long) {
        TvOptionsConfirmDialog.show(
            context = requireContext(),
            title = getString(R.string.recordings_delete_title),
            message = getString(R.string.recordings_delete_message),
            negativeLabel = getString(android.R.string.cancel),
            positiveLabel = getString(R.string.wizard_delete),
            onPositive = { deleteRecording(recordingId) }
        )
    }

    private fun deleteRecording(recordingId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            requireAppContainer().recordingManager.deleteRecording(recordingId).fold(
                onSuccess = { toast(R.string.recordings_deleted) },
                onFailure = { toast(R.string.tv_recording_error) }
            )
        }
    }

    private fun toast(messageRes: Int) {
        val context = context ?: return
        Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        railViews.clear()
        railDayKeys = emptyList()
        adapter = null
        super.onDestroyView()
    }
}
