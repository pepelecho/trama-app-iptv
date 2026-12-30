package com.trama.trama.ui.androidtv.options

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.common.PlaylistDiagnosticsFormatter
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.playlist.PlaylistViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Contenido TV de la sección Listas.
 * Misma lógica que [com.trama.trama.ui.fragments.settings.ListSettingsFragment],
 * presentación 100 % filas Opciones TV v2. Sin drag & drop: reordenar = diálogo Subir/Bajar.
 */
class TvOptionsListsSection(
    private val host: Fragment,
    private val onOpenAdd: () -> Unit,
    private val onOpenEditor: (Long) -> Unit,
    /** Notifica al shell que las filas cambiaron, con la instantánea de foco previa. */
    private val onRowsChanged: (TvOptionsFocus.FocusMemo?, TvOptionsFocus.FocusPolicy) -> Unit
) {

    private val viewModel: PlaylistViewModel by lazy {
        val container = host.requireAppContainer()
        ViewModelProvider(host, container.playlistViewModelFactory())[PlaylistViewModel::class.java]
    }

    private var rows: LinearLayout? = null
    private var observing = false
    private var playlists: List<PlaylistEntity> = emptyList()
    /** Texto de contadores ya formateado por id de lista (ver [loadDiagnostics]). */
    private val diagnosticsById = mutableMapOf<Long, String>()

    fun bind(target: LinearLayout) {
        rows = target
        ensureObserving()
        render()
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

    private fun ensureObserving() {
        if (observing) return
        observing = true
        viewModel.playlists.observe(host.viewLifecycleOwner) { list ->
            playlists = list.orEmpty()
            if (rows != null) render()
            loadDiagnostics(playlists)
        }
    }

    private fun render() {
        val rows = rows ?: return
        val ctx = host.requireContext()
        val memo = TvOptionsFocus.captureFocus(rows)
        rows.removeAllViews()

        rows.addView(
            TvOptionsRows.primaryAction(
                parent = rows,
                label = ctx.getString(R.string.wizard_add_title),
                onActivate = onOpenAdd
            ).also { it.tag = "${TAG_PREFIX}add" }
        )

        if (playlists.isEmpty()) {
            val empty = TextView(ctx).apply {
                text = ctx.getString(R.string.lists_empty_message)
                setTextColor(ctx.getColor(R.color.text_muted))
                textSize = 15f
                setPadding(8, 16, 8, 8)
                isFocusable = false
                isClickable = false
            }
            rows.addView(empty)
            onRowsChanged(memo, TvOptionsFocus.FocusPolicy.REFRESH)
            return
        }

        playlists.forEachIndexed { index, playlist ->
            val row = TvOptionsRows.actionRow(
                parent = rows,
                title = playlist.name.ifBlank { ctx.getString(R.string.form_playlist_name_hint) },
                subtitle = playlistSummary(ctx, playlist),
                trailing = ctx.getString(
                    if (playlist.enabled) R.string.tv_options_lists_active
                    else R.string.tv_options_lists_hidden
                ),
                showChevron = true,
                onActivate = { showPlaylistActions(ctx, playlist, index) }
            )
            row.tag = "${TAG_PREFIX}pl:${playlist.id}"
            rows.addView(row)
        }

        onRowsChanged(memo, TvOptionsFocus.FocusPolicy.REFRESH)
    }

    private fun playlistSummary(ctx: Context, playlist: PlaylistEntity): String {
        val typeLabel = when (playlist.type) {
            com.trama.trama.data.local.enums.PlaylistType.XTREAM -> ctx.getString(R.string.playlist_type_xtream)
            com.trama.trama.data.local.enums.PlaylistType.M3U -> ctx.getString(R.string.playlist_type_m3u)
        }
        val content = when {
            playlist.includeTv && playlist.includeVod -> ctx.getString(R.string.tv_options_lists_content_tv_vod)
            playlist.includeTv -> ctx.getString(R.string.tv_options_lists_content_tv)
            playlist.includeVod -> ctx.getString(R.string.tv_options_lists_content_vod)
            else -> ctx.getString(R.string.tv_options_lists_content_none)
        }
        // Contadores de la propia lista ("X canales · Y películas · Z series"); hasta que llegan
        // de Room la línea muestra solo tipo y contenido.
        return listOfNotNull(typeLabel, content, diagnosticsById[playlist.id]).joinToString(" · ")
    }

    /** Carga los contadores de cada lista y actualiza solo el subtítulo de su fila, sin
     *  repintar la sección (el foco no se mueve). */
    private fun loadDiagnostics(list: List<PlaylistEntity>) {
        if (list.isEmpty()) return
        host.viewLifecycleOwner.lifecycleScope.launch {
            val repository = host.requireAppContainer().playlistRepository
            val loaded = withContext(Dispatchers.IO) {
                list.associate { it.id to repository.loadContentDiagnostics(it.id) }
            }
            val ctx = host.context ?: return@launch
            loaded.forEach { (id, diagnostics) ->
                diagnosticsById[id] = PlaylistDiagnosticsFormatter.format(ctx, diagnostics)
            }
            val rows = rows ?: return@launch
            playlists.forEach { playlist ->
                val row = rows.findViewWithTag<View>("${TAG_PREFIX}pl:${playlist.id}") ?: return@forEach
                TvOptionsRows.updateSubtitle(row, playlistSummary(ctx, playlist))
            }
        }
    }

    private fun showPlaylistActions(ctx: Context, playlist: PlaylistEntity, index: Int) {
        val actions = buildList {
            add(Action.EDIT to ctx.getString(R.string.tv_options_lists_edit))
            if (index > 0) add(Action.UP to ctx.getString(R.string.tv_options_sports_priority_move_up))
            if (index < playlists.lastIndex) {
                add(Action.DOWN to ctx.getString(R.string.tv_options_sports_priority_move_down))
            }
            add(Action.DELETE to ctx.getString(R.string.wizard_delete))
        }
        TvSettingsChoiceDialog.show(ctx, playlist.name, actions.map { it.second }) { picked ->
            when (actions[picked].first) {
                Action.EDIT -> onOpenEditor(playlist.id)
                Action.UP, Action.DOWN -> {
                    val reordered = playlists.toMutableList()
                    val target = if (actions[picked].first == Action.UP) index - 1 else index + 1
                    reordered.add(target, reordered.removeAt(index))
                    viewModel.updatePositions(reordered)
                }
                Action.DELETE -> confirmDelete(ctx, playlist)
            }
        }
    }

    private fun confirmDelete(ctx: Context, playlist: PlaylistEntity) {
        TvOptionsConfirmDialog.show(
            context = ctx,
            title = ctx.getString(R.string.wizard_delete_title),
            message = ctx.getString(R.string.wizard_delete_message),
            negativeLabel = ctx.getString(R.string.tv_options_lists_cancel),
            positiveLabel = ctx.getString(R.string.wizard_delete),
            onPositive = {
                host.viewLifecycleOwner.lifecycleScope.launch {
                    val container = host.requireAppContainer()
                    withContext(Dispatchers.IO) {
                        container.playlistRefreshJobStore.cancelRefresh(playlist.id)
                        container.playlistRepository.deletePlaylist(playlist)
                    }
                    container.playlistCatalogInvalidator.invalidateAll()
                }
            }
        )
    }

    private enum class Action { EDIT, UP, DOWN, DELETE }

    private companion object {
        const val TAG_PREFIX = "lists:"
    }
}
