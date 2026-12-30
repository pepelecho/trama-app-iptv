package com.trama.trama.ui.androidtv.options

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.recording.LocalStorageAccess
import com.trama.trama.recording.RecordingDestination
import com.trama.trama.ui.filemanager.FileManagerDialog
import com.trama.trama.ui.filemanager.FileManagerResult
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.recording.RecordingMinuteOptions
import com.trama.trama.recording.RecordingSmbConfig
import com.trama.trama.reminders.ReminderMinuteOptions
import com.trama.trama.reminders.SportsEventReminderMinuteOptions
import com.trama.trama.tv.TvBackgroundLaunch
import com.trama.trama.ui.androidtv.reminders.TvReminderOverlayPrompt
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.settings.ConfigViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sección "Otros" de Opciones TV. Misma funcionalidad y mismo `ConfigViewModel` que
 * [com.trama.trama.ui.fragments.settings.OtherSettingsFragment] (móvil): grabación (márgenes,
 * almacenamiento interno o SMB con conexión y carpeta) y recordatorios (minutos de aviso).
 *
 * Variaciones TV: selectores en diálogo, campos de texto como filas editables, y el
 * almacenamiento interno se elige por RUTA con el mismo navegador de carpetas que SMB
 * ([FileManagerDialog]) tras pedir "Acceso a todos los archivos"
 * ([LocalStorageAccess]), porque en TV no hay selector de documentos del sistema. Añade la opción
 * exclusiva de TV "Despertar tras el modo de suspensión" para los recordatorios (TvDevicePrefs).
 */
class TvOptionsOtherSection(
    private val host: Fragment,
    private val onRowsChanged: (TvOptionsFocus.FocusMemo?, TvOptionsFocus.FocusPolicy) -> Unit
) {

    private val viewModel: ConfigViewModel by lazy {
        val container = host.requireAppContainer()
        ViewModelProvider(host, container.configViewModelFactory())[ConfigViewModel::class.java]
    }

    private var rows: LinearLayout? = null
    private var displayedConfig: AppConfig? = null
    private var observing = false
    private var deferredRender = false
    /** Última fila enfocada (tag): para devolver el foco tras un re-render disparado desde un diálogo. */
    private var lastFocusKey: String? = null


    fun bind(rows: LinearLayout) {
        this.rows = rows
        ensureObserving()
        val config = displayedConfig
        if (config != null) {
            render(rows, config)
        } else {
            host.viewLifecycleOwner.lifecycleScope.launch {
                val loaded = withContext(Dispatchers.IO) { host.requireAppContainer().configRepository.currentConfig() }
                if (displayedConfig == null) {
                    displayedConfig = loaded
                    this@TvOptionsOtherSection.rows?.let { render(it, loaded) }
                    onRowsChanged(null, TvOptionsFocus.FocusPolicy.ENTER)
                }
            }
        }
    }

    /**
     * La sección deja de estar a la vista (el usuario abrió otra). TODAS las secciones pintan en el
     * mismo contenedor de filas de [TvOptionsFragment]: sin soltarlo aquí, un cambio reactivo
     * posterior (config, listas, estado de deportes...) repintaba ESTA sección encima de la que el
     * usuario estaba viendo -- "estoy en General y de repente aparece Otros". [bind] lo vuelve a
     * tomar al regresar. No cancela trabajos pendientes (p. ej. un guardado en curso).
     */
    fun detach() {
        rows = null
    }

    fun onDestroyView() {
        rows = null
    }

    /**
     * Al volver a la pantalla (p. ej. desde los ajustes del sistema de "Mostrar sobre otras
     * aplicaciones"): no hay ningún callback del permiso, así que la fila que lo refleja se repinta.
     */
    fun refreshPermissionState() {
        if (rows == null) return
        displayedConfig?.let { requestRender(it) }
    }

    /** Al salir de un campo de texto: si había un re-render aplazado, hacerlo ahora. */
    fun onFieldEditExit() {
        val rows = rows ?: return
        if (deferredRender) {
            deferredRender = false
            displayedConfig?.let { requestRender(it) }
        } else {
            onRowsChanged(TvOptionsFocus.captureFocus(rows), TvOptionsFocus.FocusPolicy.REFRESH)
        }
    }

    private fun ensureObserving() {
        if (observing) return
        observing = true
        viewModel.config.observe(host.viewLifecycleOwner) { config ->
            val previous = displayedConfig
            displayedConfig = config
            if (previous == config) return@observe
            if (previous == null) {
                rows?.let { render(it, config) }
                onRowsChanged(null, TvOptionsFocus.FocusPolicy.REFRESH)
                return@observe
            }
            requestRender(config)
        }
    }

    /**
     * Re-render reactivo conservando el foco; aplazado si hay un campo de texto en edición.
     *
     * Casi todos los cambios de config llegan desde un diálogo (selector, navegador de carpetas):
     * en ese instante el foco NO está en las filas (está o estaba en el diálogo), `captureFocus`
     * devuelve null y el rebuild dejaba el foco en el rail de secciones ("se sale de la pantalla
     * sin querer"). Se recuerda la última fila enfocada y se restaura a ella.
     */
    private fun requestRender(config: AppConfig) {
        val rows = rows ?: return
        if (isEditingText(rows)) {
            deferredRender = true
            return
        }
        val memo = TvOptionsFocus.captureFocus(rows)
            ?: lastFocusKey?.let { TvOptionsFocus.FocusMemo(it, -1) }
        render(rows, config)
        onRowsChanged(memo, TvOptionsFocus.FocusPolicy.REFRESH)
    }

    private fun isEditingText(container: View): Boolean {
        val focused = container.findFocus()
        return focused is EditText && focused.isCursorVisible
    }

    private fun render(rows: LinearLayout, config: AppConfig) {
        val ctx = host.requireContext()
        rows.removeAllViews()

        // ---------------------------------------------------------------- grabación
        rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.other_settings_recording_header)))
        rows.addView(TvOptionsRows.note(rows, ctx.getString(R.string.other_settings_recording_description)))

        add(
            rows,
            choiceRow(
                rows = rows,
                title = ctx.getString(R.string.other_settings_recording_start_before),
                value = RecordingMinuteOptions.labels(ctx)
                    .getOrNull(RecordingMinuteOptions.indexOfStartBefore(config.recordingStartBeforeMinutes)),
                tag = "other:rec_start_before"
            ) {
                showChoice(R.string.other_settings_recording_start_before, RecordingMinuteOptions.labels(ctx)) { index ->
                    val minutes = RecordingMinuteOptions.minutesAt(index)
                    if (displayedConfig?.recordingStartBeforeMinutes != minutes) viewModel.setRecordingStartBeforeMinutes(minutes)
                }
            }
        )
        add(
            rows,
            choiceRow(
                rows = rows,
                title = ctx.getString(R.string.other_settings_recording_stop_after),
                value = RecordingMinuteOptions.labels(ctx)
                    .getOrNull(RecordingMinuteOptions.indexOfStopAfter(config.recordingStopAfterMinutes)),
                tag = "other:rec_stop_after"
            ) {
                showChoice(R.string.other_settings_recording_stop_after, RecordingMinuteOptions.labels(ctx)) { index ->
                    val minutes = RecordingMinuteOptions.minutesAt(index)
                    if (displayedConfig?.recordingStopAfterMinutes != minutes) viewModel.setRecordingStopAfterMinutes(minutes)
                }
            }
        )

        // ---------------------------------------------------------------- almacenamiento
        rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.other_settings_storage_header)))
        rows.addView(TvOptionsRows.note(rows, ctx.getString(R.string.other_settings_storage_description)))
        renderRecordingFolder(rows, ctx, config)

        // ---------------------------------------------------------------- recordatorios
        rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.other_settings_reminders_header)))
        add(
            rows,
            choiceRow(
                rows = rows,
                title = ctx.getString(R.string.other_settings_program_reminder_minutes),
                value = ReminderMinuteOptions.labels(ctx).getOrNull(ReminderMinuteOptions.indexOf(config.programReminderMinutes)),
                tag = "other:program_reminder"
            ) {
                showChoice(R.string.other_settings_program_reminder_minutes, ReminderMinuteOptions.labels(ctx)) { index ->
                    val minutes = ReminderMinuteOptions.minutesAt(index)
                    if (displayedConfig?.programReminderMinutes == minutes) return@showChoice
                    saveThenResyncReminders(resyncSportsFeatured = false) { setProgramReminderMinutes(minutes) }
                }
            }
        )
        add(
            rows,
            choiceRow(
                rows = rows,
                title = ctx.getString(R.string.other_settings_event_reminder_minutes),
                subtitle = ctx.getString(R.string.other_settings_event_reminder_minutes_description),
                value = SportsEventReminderMinuteOptions.labels(ctx)
                    .getOrNull(SportsEventReminderMinuteOptions.indexOf(config.eventReminderMinutes)),
                tag = "other:event_reminder"
            ) {
                showChoice(R.string.other_settings_event_reminder_minutes, SportsEventReminderMinuteOptions.labels(ctx)) { index ->
                    val minutes = SportsEventReminderMinuteOptions.minutesAt(index)
                    if (displayedConfig?.eventReminderMinutes == minutes) return@showChoice
                    saveThenResyncReminders(resyncSportsFeatured = true) { setEventReminderMinutes(minutes) }
                }
            }
        )

        // Solo TV: que el aviso salga también con otra app o el inicio de Google TV a la vista.
        // No es un interruptor: lo decide el permiso del sistema (ver TvReminderOverlayPrompt).
        val overlayGranted = TvBackgroundLaunch.canLaunchFromBackground(ctx)
        add(
            rows,
            choiceRow(
                rows = rows,
                title = ctx.getString(R.string.tv_other_reminder_outside),
                subtitle = ctx.getString(R.string.tv_other_reminder_outside_sub),
                value = ctx.getString(
                    if (overlayGranted) R.string.tv_other_reminder_outside_allowed
                    else R.string.tv_other_reminder_outside_missing
                ),
                tag = "other:reminder_outside"
            ) {
                host.activity?.let { activity ->
                    if (!TvReminderOverlayPrompt.showIfNeeded(activity, force = true)) {
                        // Ya concedido: la misma pantalla del sistema sirve para revisarlo o quitarlo.
                        TvBackgroundLaunch.overlaySettingsIntent(activity)
                            ?.let { intent -> runCatching { activity.startActivity(intent) } }
                    }
                }
            }
        )

        // Solo TV: despertar el televisor cuando salte un recordatorio (ver TvReminderWaker).
        val tvPrefs = host.requireAppContainer().tvDevicePrefs
        val wakeToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.tv_other_reminder_wake),
            subtitle = ctx.getString(R.string.tv_other_reminder_wake_sub),
            initiallyOn = tvPrefs.reminderWakeFromSleep,
            onToggle = { checked ->
                tvPrefs.reminderWakeFromSleep = checked
                if (checked) host.activity?.let { TvBackgroundLaunch.promptPermissionIfNeeded(it) }
            }
        )
        wakeToggle.view.tag = "other:reminder_wake"
        add(rows, wakeToggle.view)

        if (com.trama.trama.BuildConfig.SPLIT_VPN_AVAILABLE) {
            // ---------------------------------------------------------------- Beta
            // Registro de destinos de red para el split VPN del router (usa el SMB de Grabaciones).
            rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.other_settings_beta_header)))
            val splitVpnPrefs = ctx.getSharedPreferences(
                com.trama.trama.core.net.splitvpn.SplitVpnPrefs.FILE, Context.MODE_PRIVATE
            )
            val splitVpnToggle = TvOptionsRows.toggleRow(
                parent = rows,
                title = ctx.getString(R.string.tv_other_split_vpn),
                subtitle = ctx.getString(R.string.tv_other_split_vpn_sub),
                initiallyOn = com.trama.trama.core.net.splitvpn.SplitVpnPrefs.isEnabled(splitVpnPrefs),
                onToggle = { checked ->
                    com.trama.trama.core.net.splitvpn.DestinationRecorder.setEnabled(checked)
                }
            )
            splitVpnToggle.view.tag = "other:split_vpn"
            add(rows, splitVpnToggle.view)
        }
    }

    /** Una sola fila: el gestor de archivos elige la carpeta (local o de un servidor SMB). */
    private fun renderRecordingFolder(rows: LinearLayout, ctx: Context, config: AppConfig) {
        val path = host.requireAppContainer().recordingStorageManager.displayPath(config)
        val smb = config.recordingStorageType == RecordingStorageType.SMB && config.recordingSmbConnected
        val status = when {
            smb && path.isNullOrBlank() ->
                ctx.getString(R.string.other_settings_recording_smb_status_connected, config.recordingSmbHost.orEmpty(), config.recordingSmbShare.orEmpty())
            path.isNullOrBlank() -> ctx.getString(R.string.other_settings_recording_folder_default)
            else -> ctx.getString(R.string.other_settings_recording_folder_selected, path)
        }
        val row = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.other_settings_recording_select_folder),
            subtitle = status,
            showChevron = true,
            onActivate = { pickRecordingFolder() }
        )
        row.tag = "other:pick_folder"
        add(rows, row)
    }

    private fun pickRecordingFolder() {
        val activity = host.activity ?: return
        val container = host.requireAppContainer()
        FileManagerDialog.show(
            context = host.requireContext(),
            lifecycleOwner = host.viewLifecycleOwner,
            request = FileManagerDialog.Request(
                title = host.getString(R.string.other_settings_recording_select_folder),
                mode = FileManagerDialog.Mode.PICK_FOLDER,
                includeLocal = true,
                beforeLocal = { LocalStorageAccess.promptIfNeeded(activity) }
            ),
            smbClient = container.recordingSmbClient,
            servers = container.smbServerRepository
        ) { result ->
            viewModel.applyRecordingDestination { config ->
                when (result) {
                    is FileManagerResult.Local -> RecordingDestination.local(config, result.path)
                    is FileManagerResult.Smb -> RecordingDestination.smb(config, result.server, result.relativePath)
                }
            }
            Toast.makeText(host.requireContext(), R.string.recording_storage_folder_saved, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Cambio de "avisar N minutos antes": las alarmas ya programadas se recalculan con el valor
     * nuevo. Guardar y reprogramar van EN SERIE y en el scope de la aplicación: antes el guardado
     * (ConfigViewModel, en su propia corrutina) y la reprogramación corrían en paralelo, y si esta
     * leía la configuración antes de que aquel la escribiera, las alarmas se quedaban con los
     * minutos antiguos hasta el siguiente arranque. En el scope de la pantalla, además, salir de
     * Opciones nada más elegir cancelaba la reprogramación a medias.
     */
    private fun saveThenResyncReminders(resyncSportsFeatured: Boolean, save: suspend ConfigRepository.() -> Unit) {
        val container = host.requireAppContainer()
        container.applicationScope.launch {
            runCatching {
                container.configRepository.save()
                container.reminderScheduler.syncWithDatabase()
            }.onFailure { TramaLog.w("TvOptionsOther", "No se pudieron reprogramar los recordatorios", it) }
            if (resyncSportsFeatured) container.scheduleFeaturedSportsReminderSync()
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Añade una fila focusable y recuerda cuál es la última enfocada (ver [requestRender]). */
    private fun add(rows: LinearLayout, row: View) {
        row.setOnFocusChangeListener { v, hasFocus -> if (hasFocus) (v.tag as? String)?.let { lastFocusKey = it } }
        rows.addView(row)
    }

    private fun choiceRow(
        rows: LinearLayout,
        title: String,
        subtitle: String? = null,
        value: String?,
        tag: String,
        onActivate: () -> Unit
    ): View = TvOptionsRows.actionRow(
        parent = rows,
        title = title,
        subtitle = subtitle,
        trailing = value ?: "—",
        showChevron = true,
        onActivate = onActivate
    ).also { it.tag = tag }

    private fun showChoice(titleRes: Int, labels: List<String>, onSelected: (Int) -> Unit) {
        TvSettingsChoiceDialog.show(
            context = host.requireContext(),
            title = host.getString(titleRes),
            options = labels,
            onSelected = onSelected
        )
    }

    private fun hint(text: String): TextView = TextView(host.requireContext()).apply {
        this.text = text
        setTextColor(host.requireContext().getColor(R.color.text_muted))
        textSize = 14f
        setPadding(8, 12, 8, 12)
        isFocusable = false
        isClickable = false
    }
}
