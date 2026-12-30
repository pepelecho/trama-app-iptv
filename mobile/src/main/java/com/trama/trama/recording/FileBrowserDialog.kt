package com.trama.trama.recording

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale
import com.trama.trama.ui.common.TvButtonFocus
import kotlinx.coroutines.launch

/**
 * Navegador de carpetas/archivos genérico, con la misma presentación que tenían los selectores
 * SMB (que ahora son envoltorios de este) y válido también para el almacenamiento local del
 * dispositivo ([LocalFileSource]). Un solo componente para "elegir carpeta" y "elegir archivo".
 *
 * TV: las filas son focusables (antes solo eran clicables y el mando no podía bajar por la lista,
 * únicamente llegaba a los botones), el foco arranca en la primera fila y BACK sube una carpeta
 * antes de cerrar el diálogo. En móvil no cambia nada visible (modo táctil).
 */
object FileBrowserDialog {

    data class Entry(val name: String, val path: String, val isDirectory: Boolean)

    enum class Mode { PICK_FOLDER, PICK_FILE }

    interface Source {
        /** Ruta inicial (p. ej. "" para la raíz del recurso SMB o la lista de volúmenes locales). */
        val rootPath: String
        suspend fun list(path: String): Result<List<Entry>>
        /** `null` si [path] ya es la raíz (no se puede subir más). */
        fun parent(path: String): String?
        fun displayPath(path: String): String
    }

    fun show(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        title: CharSequence,
        mode: Mode,
        source: Source,
        fileFilter: ((Entry) -> Boolean)? = null,
        onPicked: (String) -> Unit
    ): AlertDialog {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_file_browser, null)
        content.findViewById<TextView>(R.id.tvFileBrowserTitle).text = title
        val pathLabel = content.findViewById<TextView>(R.id.tvFileBrowserPath)
        val list = content.findViewById<RecyclerView>(R.id.fileBrowserList)
        val emptyLabel = content.findViewById<TextView>(R.id.tvFileBrowserEmpty)
        val loading = content.findViewById<ProgressBar>(R.id.fileBrowserLoading)
        val backButton = content.findViewById<MaterialButton>(R.id.btnFileBrowserBack)
        val cancelButton = content.findViewById<MaterialButton>(R.id.btnFileBrowserCancel)
        val selectButton = content.findViewById<MaterialButton>(R.id.btnFileBrowserSelect)
        val isTelevision = AppLocale.isTelevision(context)

        selectButton.isVisible = mode == Mode.PICK_FOLDER
        // TV: borde blanco al enfocar los botones (los de texto no marcan el foco por sí solos).
        TvButtonFocus.apply(backButton, cancelButton, selectButton)
        var currentPath = source.rootPath

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(content)
            .setCancelable(true)
            .create()

        lateinit var adapter: EntryAdapter
        lateinit var load: (String) -> Unit

        adapter = EntryAdapter(isTelevision) { entry ->
            if (entry.isDirectory) {
                currentPath = entry.path
                load(currentPath)
            } else if (mode == Mode.PICK_FILE) {
                onPicked(entry.path)
                dialog.dismiss()
            }
        }
        list.layoutManager = LinearLayoutManager(context)
        list.adapter = adapter

        fun navigateUp(): Boolean {
            val parent = source.parent(currentPath) ?: return false
            currentPath = parent
            load(currentPath)
            return true
        }

        load = { path ->
            pathLabel.text = source.displayPath(path)
            backButton.isEnabled = source.parent(path) != null
            loading.isVisible = true
            list.isVisible = false
            emptyLabel.isVisible = false
            lifecycleOwner.lifecycleScope.launch {
                val result = source.list(path)
                if (currentPath != path) return@launch
                loading.isVisible = false
                result.fold(
                    onSuccess = { raw ->
                        val entries = if (mode == Mode.PICK_FOLDER) {
                            raw.filter { it.isDirectory }
                        } else {
                            raw.filter { it.isDirectory || fileFilter?.invoke(it) != false }
                        }
                        list.isVisible = entries.isNotEmpty()
                        emptyLabel.isVisible = entries.isEmpty()
                        emptyLabel.setText(R.string.dialog_smb_file_picker_empty)
                        adapter.submitList(entries) {
                            if (!isTelevision) return@submitList
                            // El foco empieza en la lista (o en el botón que tenga sentido si está vacía).
                            if (entries.isNotEmpty()) {
                                list.post { list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
                            } else if (mode == Mode.PICK_FOLDER) {
                                selectButton.requestFocus()
                            } else if (backButton.isEnabled) {
                                backButton.requestFocus()
                            } else {
                                cancelButton.requestFocus()
                            }
                        }
                    },
                    onFailure = { error ->
                        adapter.submitList(emptyList())
                        list.isVisible = false
                        emptyLabel.isVisible = true
                        emptyLabel.text = context.getString(
                            R.string.other_settings_recording_smb_connect_error,
                            error.message ?: context.getString(R.string.recording_storage_error_unknown)
                        )
                        if (isTelevision) (if (backButton.isEnabled) backButton else cancelButton).requestFocus()
                    }
                )
            }
        }

        backButton.setOnClickListener { navigateUp() }
        cancelButton.setOnClickListener { dialog.dismiss() }
        selectButton.setOnClickListener {
            onPicked(currentPath)
            dialog.dismiss()
        }
        // BACK del mando: subir una carpeta mientras se pueda; en la raíz, cerrar como siempre.
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) return@setOnKeyListener source.parent(currentPath) != null
            if (event.action == KeyEvent.ACTION_UP) return@setOnKeyListener navigateUp()
            false
        }

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        load(currentPath)
        return dialog
    }

    private class EntryAdapter(
        private val focusableRows: Boolean,
        private val onEntryClick: (Entry) -> Unit
    ) : ListAdapter<Entry, EntryAdapter.ViewHolder>(DiffCallback) {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.ivSmbBrowseEntryIcon)
            val name: TextView = view.findViewById(R.id.tvSmbBrowseEntryName)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_smb_browse_entry, parent, false)
            if (focusableRows) {
                // TV: fila navegable con el mando. El aspecto del foco lo pone el propio layout de
                // TV (layout-television/item_smb_browse_entry.xml, con su selector de fondo).
                view.isFocusable = true
                view.isFocusableInTouchMode = false
                view.background?.mutate()
            }
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val entry = getItem(position)
            holder.name.text = entry.name
            holder.icon.setImageResource(
                if (entry.isDirectory) R.drawable.ic_file_browser_folder else R.drawable.ic_file_browser_file
            )
            holder.itemView.setOnClickListener { onEntryClick(entry) }
        }

        private object DiffCallback : DiffUtil.ItemCallback<Entry>() {
            override fun areItemsTheSame(oldItem: Entry, newItem: Entry): Boolean = oldItem.path == newItem.path
            override fun areContentsTheSame(oldItem: Entry, newItem: Entry): Boolean = oldItem == newItem
        }
    }
}
