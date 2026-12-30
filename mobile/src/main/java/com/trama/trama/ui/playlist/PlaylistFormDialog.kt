package com.trama.trama.ui.playlist

import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.databinding.DialogPlaylistFormBinding

object PlaylistFormDialog {

    fun show(
        host: Fragment,
        viewModel: PlaylistViewModel,
        existing: PlaylistEntity? = null,
        type: PlaylistType? = null,
        onDismiss: (() -> Unit)? = null
    ) {
        val binding = DialogPlaylistFormBinding.inflate(LayoutInflater.from(host.requireContext()))
        val dialog = AlertDialog.Builder(host.requireContext(), R.style.Theme_Trama_Dialog)
            .setView(binding.root)
            .create()

        configureForm(binding, existing, type)
        bindActions(host, binding, dialog, viewModel, existing)

        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private fun configureForm(
        binding: DialogPlaylistFormBinding,
        existing: PlaylistEntity?,
        type: PlaylistType?
    ) {
        when {
            existing != null -> {
                binding.tvDialogTitle.setText(R.string.wizard_edit_title)
                binding.playlistFormView.populate(existing)
                binding.btnDelete.visibility = View.VISIBLE
            }

            type != null -> {
                binding.tvDialogTitle.setText(R.string.wizard_add_title)
                binding.playlistFormView.setType(type)
                binding.btnDelete.visibility = View.GONE
            }
        }
    }

    private fun bindActions(
        host: Fragment,
        binding: DialogPlaylistFormBinding,
        dialog: AlertDialog,
        viewModel: PlaylistViewModel,
        existing: PlaylistEntity?
    ) {
        binding.btnClose.setOnClickListener { dialog.dismiss() }

        binding.btnSave.setOnClickListener {
            if (PlaylistFormActions.save(binding.playlistFormView, viewModel, existing)) {
                Toast.makeText(host.requireContext(), "Lista guardada", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        binding.btnDelete.setOnClickListener {
            existing?.let { playlist ->
                MaterialAlertDialogBuilder(host.requireContext())
                    .setTitle("Eliminar lista")
                    .setMessage("¿Estás seguro de que deseas eliminar esta lista?")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Eliminar") { _, _ ->
                        viewModel.deletePlaylist(playlist)
                        Toast.makeText(host.requireContext(), "Lista eliminada", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                    .show()
            }
        }
    }
}
