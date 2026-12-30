package com.trama.trama.ui.filemanager

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.data.local.entities.SmbServerEntity
import com.trama.trama.data.repository.SmbServerRepository
import com.trama.trama.data.repository.toRecordingConfig
import com.trama.trama.recording.LocalStorageAccess
import com.trama.trama.recording.RecordingSmbClient
import com.trama.trama.ui.androidtv.options.TvOptionsRows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Gestor de archivos único de Trama (TV y móvil): una sola ventana con tres pantallas.
 *
 *  - **Ubicaciones**: almacenamiento local (solo si [Request.includeLocal]), servidores SMB guardados
 *    y «Añadir servidor SMB».
 *  - **Servidor**: formulario (nombre, dirección, recurso, usuario, contraseña). Al guardar, el
 *    servidor queda en la lista aunque después no se elija ninguna carpeta.
 *  - **Navegador**: carpetas y archivos con ruta visible, «Subir» y, según el modo, «Usar esta
 *    carpeta» o elegir un archivo con OK.
 *
 * Devuelve un [FileManagerResult]: ruta local, o servidor + ruta relativa a su recurso compartido.
 */
object FileManagerDialog {

    enum class Mode { PICK_FOLDER, PICK_FILE }

    data class Request(
        val title: CharSequence,
        val mode: Mode,
        /** Móvil: false (el almacenamiento local usa el selector del sistema). TV: true. */
        val includeLocal: Boolean,
        /** Solo en [Mode.PICK_FILE]: qué archivos se muestran (las carpetas siempre). */
        val fileFilter: ((String) -> Boolean)? = null,
        /** Se llama antes de entrar en un volumen local; si devuelve false (falta permiso) no se entra. */
        val beforeLocal: (() -> Boolean)? = null
    )

    fun show(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        request: Request,
        smbClient: RecordingSmbClient,
        servers: SmbServerRepository,
        onPicked: (FileManagerResult) -> Unit
    ): AlertDialog {
        val controller = Controller(context, lifecycleOwner, request, smbClient, servers, onPicked)
        return controller.show()
    }

    // ---- Modelo interno -------------------------------------------------------------------------

    private sealed interface Place {
        data class Local(val volume: LocalVolume) : Place
        data class Smb(val server: SmbServerEntity) : Place
    }

    private sealed interface Screen {
        data object Locations : Screen
        data class Browse(val place: Place, val path: String) : Screen
        data class Form(val server: SmbServerEntity?) : Screen
    }

    private data class Entry(
        val name: String,
        val path: String,
        val isDirectory: Boolean,
        val size: Long = -1,
        val modifiedAt: Long = -1
    )

    private class Row(
        val iconRes: Int,
        val title: String,
        val detail: String? = null,
        val meta: String? = null,
        val onClick: () -> Unit,
        /** Solo filas de servidor: botones de editar y borrar al final de la fila. */
        val onEdit: (() -> Unit)? = null,
        val onDelete: (() -> Unit)? = null,
        val isHeader: Boolean = false
    )

    // ---- Controlador ----------------------------------------------------------------------------

    private class Controller(
        private val context: Context,
        private val owner: LifecycleOwner,
        private val request: Request,
        private val smbClient: RecordingSmbClient,
        private val servers: SmbServerRepository,
        private val onPicked: (FileManagerResult) -> Unit
    ) {
        private val content: View = LayoutInflater.from(context).inflate(R.layout.dialog_file_manager, null)
        private val title = content.findViewById<TextView>(R.id.tvFmTitle)
        private val crumbs = content.findViewById<TextView>(R.id.tvFmCrumbs)
        private val list = content.findViewById<RecyclerView>(R.id.fmList)
        private val formScroll = content.findViewById<ScrollView>(R.id.fmFormScroll)
        private val form = content.findViewById<LinearLayout>(R.id.fmForm)
        private val empty = content.findViewById<TextView>(R.id.tvFmEmpty)
        private val loading = content.findViewById<ProgressBar>(R.id.fmLoading)
        private val hint = content.findViewById<TextView>(R.id.tvFmHint)
        private val notice = content.findViewById<TextView>(R.id.tvFmNotice)
        private val btnUp = content.findViewById<TextView>(R.id.btnFmUp)
        private val btnCancel = content.findViewById<TextView>(R.id.btnFmCancel)
        private val btnPrimary = content.findViewById<TextView>(R.id.btnFmPrimary)

        private val isTelevision = com.trama.trama.core.util.AppLocale.isTelevision(context)
        private val adapter = RowAdapter()
        private lateinit var dialog: AlertDialog
        private var screen: Screen = Screen.Locations
        private var job: Job? = null
        private var serverCount = 0
        private var backDownSeen = false

        private var fieldName: EditText? = null
        private var fieldHost: EditText? = null
        private var fieldShare: EditText? = null
        private var fieldUser: EditText? = null
        private var fieldPassword: EditText? = null

        private val localVolumes: List<LocalVolume> by lazy {
            if (!request.includeLocal) emptyList()
            else LocalStorageAccess.mountedVolumes(context).map { entry ->
                val free = runCatching { File(entry.path).usableSpace }.getOrDefault(0L)
                LocalVolume(
                    name = entry.name,
                    path = entry.path,
                    detail = if (free > 0) context.getString(R.string.fm_free_space, FileManagerModel.formatSize(free)) else ""
                )
            }
        }

        fun show(): AlertDialog {
            btnUp.text = context.getString(R.string.fm_up)
            btnCancel.text = context.getString(android.R.string.cancel)
            list.layoutManager = LinearLayoutManager(context)
            list.adapter = adapter

            btnUp.setOnClickListener { goUp() }
            btnCancel.setOnClickListener { dialog.dismiss() }
            btnPrimary.setOnClickListener { onPrimaryClicked() }
            listOf(btnUp, btnCancel, btnPrimary).forEach { button ->
                button.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                    ) {
                        button.performClick()
                        true
                    } else {
                        false
                    }
                }
            }

            dialog = MaterialAlertDialogBuilder(context)
                .setView(content)
                .setCancelable(true)
                .create()
            // BACK del mando: retroceder una pantalla mientras se pueda; en Ubicaciones, cerrar.
            dialog.setOnKeyListener { _, keyCode, event ->
                if (keyCode != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
                // Escribiendo en un campo: Atrás solo sale de la edición (y cierra el teclado).
                val editing = dialog.currentFocus as? com.trama.trama.ui.androidtv.options.TvFieldEditText
                if (editing != null && editing.isCursorVisible) {
                    if (event.action == KeyEvent.ACTION_DOWN) editing.onImeBack?.invoke()
                    return@setOnKeyListener true
                }
                if (screen == Screen.Locations) return@setOnKeyListener false
                // Solo se retrocede si el diálogo vio también la pulsación (DOWN): si el campo de
                // texto la consumió para cerrar el teclado, el UP suelto no debe subir de pantalla.
                if (event.action == KeyEvent.ACTION_DOWN) backDownSeen = true
                if (event.action == KeyEvent.ACTION_UP) {
                    if (backDownSeen) goUp()
                    backDownSeen = false
                }
                true
            }
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialog.show()
            // Los campos del formulario se crean después de mostrar la ventana: sin quitar estas
            // marcas (AlertDialog solo lo hace si ya hay un campo de texto al crearla) el teclado
            // no recibe la escritura.
            dialog.window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            )
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val metrics = context.resources.displayMetrics
            val width = minOf(metrics.widthPixels * 9 / 10, (720 * metrics.density).toInt())
            if (isTelevision) {
                // TV: alto fijo (90 % de la pantalla); el título y los botones quedan siempre a la vista.
                dialog.window?.setLayout(width, metrics.heightPixels * 9 / 10)
            } else {
                // Móvil: la ventana se ajusta al contenido (centrada) y la lista/formulario no pasan del 55 % del alto.
                dialog.window?.setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
                val cap = metrics.heightPixels * 55 / 100
                (list as? MaxHeightRecyclerView)?.maxHeightPx = cap
                (formScroll as? MaxHeightScrollView)?.maxHeightPx = cap
            }
            owner.lifecycleScope.launch {
                serverCount = servers.all().size
                // Sin nada que listar (móvil sin servidores): directo al formulario.
                if (!request.includeLocal && serverCount == 0) navigate(Screen.Form(null)) else navigate(Screen.Locations)
            }
            return dialog
        }

        // ---- Navegación ------------------------------------------------------------------------

        private fun hasLocations(): Boolean = request.includeLocal || serverCount > 0

        private fun navigate(next: Screen) {
            job?.cancel()
            screen = next
            when (next) {
                Screen.Locations -> showLocations()
                is Screen.Browse -> showBrowse(next)
                is Screen.Form -> showForm(next.server)
            }
        }

        private fun goUp() {
            when (val current = screen) {
                Screen.Locations -> dialog.dismiss()
                is Screen.Form ->
                    if (hasLocations()) navigate(Screen.Locations) else dialog.dismiss()
                is Screen.Browse -> {
                    val parent = parentOf(current.place, current.path)
                    if (parent == null) navigate(Screen.Locations) else navigate(Screen.Browse(current.place, parent))
                }
            }
        }

        /** Raíz de un servidor sin recurso fijo: lista de recursos, donde aún no se puede «usar esta carpeta». */
        private fun isShareList(browse: Screen.Browse): Boolean =
            (browse.place as? Place.Smb)?.server?.share.isNullOrBlank() && browse.path.isBlank()

        private fun parentOf(place: Place, path: String): String? = when (place) {
            is Place.Smb -> RecordingSmbClient.parentPath(path)
            is Place.Local -> if (path.trimEnd('/') == place.volume.path.trimEnd('/')) null else File(path).parent
        }

        private fun setChrome(
            titleText: CharSequence,
            crumbText: String?,
            up: String?,
            primary: String?,
            showList: Boolean,
            showForm: Boolean,
            hintText: String? = null
        ) {
            title.text = titleText
            crumbs.isVisible = !crumbText.isNullOrBlank()
            crumbs.text = crumbText.orEmpty()
            btnUp.isVisible = up != null
            btnUp.text = up.orEmpty()
            btnPrimary.isVisible = primary != null
            btnPrimary.text = primary.orEmpty()
            list.isVisible = showList
            formScroll.isVisible = showForm
            empty.isVisible = false
            loading.isVisible = false
            hint.isVisible = hintText != null
            hint.text = hintText.orEmpty()
            notice.isVisible = false
        }

        private enum class NoticeKind { ERROR, WARNING }

        /** Aviso en recuadro: rojo para errores, ámbar para advertencias (campos vacíos y similares). */
        private fun showNotice(kind: NoticeKind, text: String) {
            val (background, color, icon) = when (kind) {
                NoticeKind.ERROR -> Triple(R.drawable.bg_error_banner, 0xFFFF9A9A.toInt(), R.drawable.ic_error_outline)
                NoticeKind.WARNING -> Triple(R.drawable.bg_warning_banner, context.getColor(R.color.warning_text), R.drawable.ic_error_outline)
            }
            notice.setBackgroundResource(background)
            notice.setTextColor(color)
            notice.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            notice.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(color)
            notice.text = text
            notice.isVisible = true
            hint.isVisible = false
        }

        // ---- Pantalla: ubicaciones --------------------------------------------------------------

        private fun showLocations() {
            setChrome(
                titleText = request.title,
                crumbText = null,
                up = null,
                primary = null,
                showList = true,
                showForm = false
            )
            loading.isVisible = true
            list.isVisible = false
            job = owner.lifecycleScope.launch {
                val saved = servers.all()
                serverCount = saved.size
                loading.isVisible = false
                list.isVisible = true
                val items = FileManagerModel.locations(localVolumes, saved, request.includeLocal)
                val rows = items.map { item ->
                    when (item) {
                        is LocationItem.Local -> Row(
                            iconRes = R.drawable.ic_fm_storage,
                            title = item.volume.name,
                            detail = item.volume.detail.ifBlank { null },
                            onClick = {
                                if (request.beforeLocal?.invoke() != false) {
                                    navigate(Screen.Browse(Place.Local(item.volume), item.volume.path))
                                }
                            }
                        )
                        is LocationItem.Server -> Row(
                            iconRes = R.drawable.ic_fm_server,
                            title = item.server.name,
                            detail = "\\\\${item.server.host}" + item.server.share.takeIf { it.isNotBlank() }?.let { "\\$it" }.orEmpty(),
                            onClick = { navigate(Screen.Browse(Place.Smb(item.server), "")) },
                            onEdit = { navigate(Screen.Form(item.server)) },
                            onDelete = { deleteServer(item.server) }
                        )
                        LocationItem.AddServer -> Row(
                            iconRes = R.drawable.ic_fm_add,
                            title = context.getString(R.string.fm_add_server),
                            detail = context.getString(R.string.fm_add_server_detail),
                            onClick = { navigate(Screen.Form(null)) }
                        )
                    }
                }
                val withHeaders = buildList {
                    if (request.includeLocal && localVolumes.isNotEmpty()) {
                        add(Row(0, context.getString(R.string.fm_group_device), onClick = {}, isHeader = true))
                    }
                    rows.forEachIndexed { index, row ->
                        if (items[index] is LocationItem.Server && items.take(index).none { it is LocationItem.Server }) {
                            add(Row(0, context.getString(R.string.fm_group_servers), onClick = {}, isHeader = true))
                        }
                        if (items[index] is LocationItem.AddServer && saved.isEmpty()) {
                            add(Row(0, context.getString(R.string.fm_group_servers), onClick = {}, isHeader = true))
                        }
                        add(row)
                    }
                }
                adapter.submit(withHeaders)
                focusFirstRow()
            }
        }

        // ---- Pantalla: formulario de servidor ---------------------------------------------------

        private fun showForm(existing: SmbServerEntity?) {
            setChrome(
                titleText = context.getString(
                    if (existing == null) R.string.fm_server_title_new else R.string.fm_server_title_edit
                ),
                crumbText = null,
                up = null,
                primary = context.getString(R.string.fm_save),
                showList = false,
                showForm = true
            )
            form.removeAllViews()
            fun addField(
                label: Int,
                value: String?,
                hintRes: Int? = null,
                inputType: Int = InputType.TYPE_CLASS_TEXT
            ): EditText {
                if (!isTelevision) {
                    val item = LayoutInflater.from(context).inflate(R.layout.item_fm_field_mobile, form, false)
                    item.findViewById<TextView>(R.id.tvFmFieldLabel).text = context.getString(label)
                    val edit = item.findViewById<EditText>(R.id.etFmFieldValue)
                    edit.setText(value.orEmpty())
                    edit.hint = hintRes?.let(context::getString)
                    edit.inputType = inputType
                    // Toda la caja es pulsable, no solo la línea de texto.
                    item.findViewById<View>(R.id.fmFieldBox).setOnClickListener {
                        edit.requestFocus()
                        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                            .showSoftInput(edit, 0)
                    }
                    form.addView(item)
                    return edit
                }
                val row = TvOptionsRows.fieldRow(
                    parent = form,
                    label = context.getString(label),
                    initialValue = value.orEmpty(),
                    hint = hintRes?.let(context::getString),
                    inputType = inputType
                )
                form.addView(row)
                return row.findViewById(R.id.etOptionsFieldValue)
            }
            fieldName = addField(R.string.fm_field_name, existing?.name, R.string.fm_field_name_hint)
            fieldHost = addField(R.string.fm_field_host, existing?.host, R.string.fm_field_host_hint)
            fieldShare = addField(R.string.fm_field_share, existing?.share, R.string.fm_field_share_hint)
            fieldUser = addField(R.string.fm_field_user, existing?.username, R.string.form_user_hint)
            fieldPassword = addField(
                R.string.fm_field_password,
                existing?.password,
                R.string.form_password_hint,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            )
            if (isTelevision) form.post { (fieldName?.parent as? ViewGroup)?.requestFocus() }
        }

        private fun saveForm() {
            val existing = (screen as? Screen.Form)?.server
            val candidate = SmbServerEntity(
                id = existing?.id ?: 0L,
                name = fieldName?.text?.toString().orEmpty(),
                host = fieldHost?.text?.toString().orEmpty(),
                share = fieldShare?.text?.toString().orEmpty(),
                username = fieldUser?.text?.toString(),
                password = fieldPassword?.text?.toString()
            )
            owner.lifecycleScope.launch {
                servers.save(candidate).fold(
                    onSuccess = { id ->
                        serverCount = servers.all().size
                        val saved = servers.get(id) ?: return@fold
                        navigate(Screen.Browse(Place.Smb(saved), ""))
                    },
                    onFailure = { showNotice(NoticeKind.WARNING, context.getString(R.string.fm_error_fields)) }
                )
            }
        }

        /** Borra el servidor sin pedir confirmación y refresca la lista de ubicaciones. */
        private fun deleteServer(server: SmbServerEntity) {
            owner.lifecycleScope.launch {
                servers.delete(server.id)
                serverCount = servers.all().size
                if (hasLocations()) navigate(Screen.Locations) else navigate(Screen.Form(null))
            }
        }

        // ---- Pantalla: navegador ----------------------------------------------------------------

        private fun showBrowse(browse: Screen.Browse) {
            val crumbParts = when (val place = browse.place) {
                is Place.Smb -> FileManagerModel.smbBreadcrumb(place.server, browse.path)
                is Place.Local -> FileManagerModel.localBreadcrumb(place.volume.name, place.volume.path, browse.path)
            }
            val atRoot = parentOf(browse.place, browse.path) == null
            setChrome(
                titleText = request.title,
                crumbText = crumbParts.joinToString("  ›  "),
                up = context.getString(if (atRoot) R.string.fm_locations else R.string.fm_up),
                primary = if (request.mode == Mode.PICK_FOLDER && !isShareList(browse)) context.getString(R.string.fm_use_folder) else null,
                showList = false,
                showForm = false
            )
            loading.isVisible = true
            job = owner.lifecycleScope.launch {
                val result = listEntries(browse.place, browse.path)
                if (screen != browse) return@launch
                loading.isVisible = false
                result.fold(
                    onSuccess = { raw ->
                        val visible = raw.filter {
                            it.isDirectory || (request.mode == Mode.PICK_FILE && request.fileFilter?.invoke(it.name) != false)
                        }
                        if (visible.isEmpty()) {
                            list.isVisible = false
                            empty.isVisible = true
                            empty.setText(
                                if (request.mode == Mode.PICK_FOLDER) R.string.fm_empty_folder_only else R.string.fm_empty_folder
                            )
                            if (request.mode == Mode.PICK_FOLDER) btnPrimary.requestFocus() else btnUp.requestFocus()
                            return@fold
                        }
                        list.isVisible = true
                        adapter.submit(visible.map { entry -> rowFor(browse, entry) })
                        focusFirstRow()
                    },
                    onFailure = { error ->
                        list.isVisible = false
                        empty.isVisible = false
                        showNotice(
                            NoticeKind.ERROR,
                            context.getString(
                                R.string.fm_error_connect,
                                error.message ?: context.getString(R.string.recording_storage_error_unknown)
                            )
                        )
                        btnUp.requestFocus()
                    }
                )
            }
        }

        private fun rowFor(browse: Screen.Browse, entry: Entry): Row {
            val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
            val meta = buildList {
                if (!entry.isDirectory && entry.size >= 0) add(FileManagerModel.formatSize(entry.size))
                if (entry.modifiedAt > 0) add(dateFormat.format(Date(entry.modifiedAt)))
            }.joinToString("  ·  ").ifBlank { null }
            return Row(
                iconRes = if (entry.isDirectory) R.drawable.ic_file_browser_folder else R.drawable.ic_file_browser_file,
                title = entry.name,
                meta = meta,
                onClick = {
                    if (entry.isDirectory) {
                        navigate(Screen.Browse(browse.place, entry.path))
                    } else if (request.mode == Mode.PICK_FILE) {
                        finish(browse.place, entry.path)
                    }
                }
            )
        }

        private suspend fun listEntries(place: Place, path: String): Result<List<Entry>> = when (place) {
            is Place.Smb -> {
                val (server, inner) = FileManagerModel.resolveShare(place.server, path)
                if (place.server.share.isBlank() && server.share.isBlank()) {
                    // Raíz de un servidor sin recurso fijo: los recursos compartidos son las carpetas.
                    smbClient.listShares(server.toRecordingConfig()).map { names ->
                        names.map { Entry(name = it, path = it, isDirectory = true) }
                    }
                } else {
                    smbClient.listEntries(server.toRecordingConfig(), inner).map { list ->
                        list.map {
                            // Las rutas devueltas son del interior del recurso: se prefijan con él.
                            val full = if (place.server.share.isBlank()) "${server.share}/${it.path}" else it.path
                            Entry(it.name, full, it.isDirectory, it.size, it.modifiedAt)
                        }
                    }
                }
            }
            is Place.Local -> withContext(Dispatchers.IO) {
                runCatching {
                    val children = File(path).listFiles()
                        ?: throw IllegalStateException(context.getString(R.string.recording_storage_error_unknown))
                    children
                        .filter { !it.name.startsWith(".") }
                        .map {
                            Entry(
                                name = it.name,
                                path = it.absolutePath,
                                isDirectory = it.isDirectory,
                                size = if (it.isDirectory) -1 else it.length(),
                                modifiedAt = it.lastModified()
                            )
                        }
                        .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                }
            }
        }

        // ---- Acciones ---------------------------------------------------------------------------

        private fun onPrimaryClicked() {
            when (val current = screen) {
                is Screen.Form -> saveForm()
                is Screen.Browse -> if (request.mode == Mode.PICK_FOLDER) finish(current.place, current.path)
                Screen.Locations -> Unit
            }
        }

        private fun finish(place: Place, path: String) {
            dialog.dismiss()
            onPicked(
                when (place) {
                    is Place.Local -> FileManagerResult.Local(path)
                    is Place.Smb -> FileManagerModel.resolveShare(place.server, path)
                        .let { (server, inner) -> FileManagerResult.Smb(server, inner) }
                }
            )
        }

        private fun focusFirstRow() {
            list.post {
                for (i in 0 until list.childCount) {
                    val child = list.getChildAt(i)
                    if (child.requestFocus()) break
                }
            }
        }

        // ---- Adaptador --------------------------------------------------------------------------

        private inner class RowAdapter : RecyclerView.Adapter<RowAdapter.Holder>() {
            private var rows: List<Row> = emptyList()

            inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
                val icon: android.widget.ImageView? = view.findViewById(R.id.ivFmRowIcon)
                val title: TextView? = view.findViewById(R.id.tvFmRowTitle)
                val detail: TextView? = view.findViewById(R.id.tvFmRowDetail)
                val meta: TextView? = view.findViewById(R.id.tvFmRowMeta)
                val main: View? = view.findViewById(R.id.fmRowMain)
                val edit: android.widget.ImageView? = view.findViewById(R.id.ivFmRowEdit)
                val delete: android.widget.ImageView? = view.findViewById(R.id.ivFmRowDelete)
            }

            fun submit(newRows: List<Row>) {
                rows = newRows
                notifyDataSetChanged()
            }

            override fun getItemViewType(position: Int): Int = if (rows[position].isHeader) 1 else 0

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
                val layout = if (viewType == 1) R.layout.item_file_manager_header else R.layout.item_file_manager_row
                return Holder(LayoutInflater.from(parent.context).inflate(layout, parent, false))
            }

            override fun getItemCount(): Int = rows.size

            override fun onBindViewHolder(holder: Holder, position: Int) {
                val row = rows[position]
                if (row.isHeader) {
                    (holder.itemView as TextView).text = row.title
                    return
                }
                holder.icon?.setImageResource(row.iconRes)
                holder.title?.text = row.title
                if (isTelevision) {
                    holder.detail?.isVisible = row.detail != null
                    holder.detail?.text = row.detail.orEmpty()
                    holder.meta?.isVisible = row.meta != null
                    holder.meta?.text = row.meta.orEmpty()
                } else {
                    // Móvil: poco ancho. El tamaño y la fecha van bajo el nombre y el nombre puede ocupar 2 líneas.
                    val second = listOfNotNull(row.detail, row.meta).joinToString("  ·  ")
                    holder.detail?.isVisible = second.isNotEmpty()
                    holder.detail?.text = second
                    holder.meta?.isVisible = false
                    holder.title?.maxLines = 2
                }
                holder.main?.setOnClickListener { row.onClick() }
                // Fila de servidor: las tres celdas se ven como una sola barra (solo la izquierda lleva esquinas).
                holder.main?.setBackgroundResource(
                    if (row.onEdit != null) R.drawable.fm_row_start else R.drawable.fm_row
                )
                holder.edit?.isVisible = row.onEdit != null
                holder.edit?.setOnClickListener { row.onEdit?.invoke() }
                holder.delete?.isVisible = row.onDelete != null
                holder.delete?.setOnClickListener { row.onDelete?.invoke() }
            }
        }
    }
}
