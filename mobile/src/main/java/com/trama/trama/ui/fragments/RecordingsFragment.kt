package com.trama.trama.ui.fragments

import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.databinding.FragmentRecordingsBinding
import com.trama.trama.ui.content.RecordingDisplayMapper
import com.trama.trama.ui.content.adapter.RecordingAdapter
import com.trama.trama.ui.content.model.RecordingItem
import com.trama.trama.ui.player.VodPlayerIntent
import kotlinx.coroutines.launch

class RecordingsFragment : BaseFragment<FragmentRecordingsBinding>(FragmentRecordingsBinding::inflate) {

    private var adapter: RecordingAdapter? = null
    private var stopInProgress = false

    override fun initComponents() {
        binding.recordingsList.layoutManager = LinearLayoutManager(requireContext())
        binding.emptyStateBanner.setMessage(getString(R.string.recordings_empty))
        observeRecordings()
    }

    private fun observeRecordings() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val manager = TramaApplication.from(requireContext()).container.recordingManager
                manager.observeRecordingsForDisplay().collect { items ->
                    if (adapter == null) {
                        bindRecordings(items.toMutableList())
                    } else {
                        adapter?.replaceItems(items)
                    }
                    updateEmptyState(items.isEmpty())
                }
            }
        }
    }

    private fun bindRecordings(items: MutableList<RecordingItem>) {
        val listAdapter = RecordingAdapter(
            items = items,
            onPlayItem = { item -> playRecording(item) },
            onRemoveItem = { item -> confirmDelete(item) },
            onStopRecording = { item -> confirmStopRecording(item) }
        )
        adapter = listAdapter
        binding.recordingsList.adapter = listAdapter
        updateEmptyState(items.isEmpty())
    }

    private fun updateEmptyState(isEmpty: Boolean) {
        binding.emptyStateBanner.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.recordingsList.visibility = View.VISIBLE
    }

    private fun playRecording(item: RecordingItem) {
        val recordingId = RecordingDisplayMapper.recordingIdFromKey(item.sourceKey) ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val manager = TramaApplication.from(requireContext()).container.recordingManager
            manager.resolvePlaybackUrl(recordingId).fold(
                onSuccess = { url ->
                    val intent = VodPlayerIntent.create(
                        context = requireContext(),
                        videoUrl = url,
                        title = item.titulo,
                        recordingId = recordingId
                    )
                    startActivity(intent)
                },
                onFailure = {
                    Toast.makeText(
                        requireContext(),
                        R.string.recordings_play_error,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }
    }

    private fun confirmStopRecording(item: RecordingItem) {
        val recordingId = RecordingDisplayMapper.recordingIdFromKey(item.sourceKey) ?: return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.recordings_stop_title)
            .setMessage(R.string.recordings_stop_message)
            .setPositiveButton(R.string.recordings_stop_active) { _, _ ->
                stopRecording(recordingId)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun stopRecording(recordingId: Long) {
        if (stopInProgress) return
        stopInProgress = true
        viewLifecycleOwner.lifecycleScope.launch {
            val manager = TramaApplication.from(requireContext()).container.recordingManager
            try {
                manager.stopActiveRecording(recordingId).fold(
                    onSuccess = {
                        Toast.makeText(
                            requireContext(),
                            R.string.recordings_stopped,
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onFailure = {
                        Toast.makeText(
                            requireContext(),
                            R.string.tv_recording_error,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            } finally {
                stopInProgress = false
            }
        }
    }

    private fun confirmDelete(item: RecordingItem) {
        val recordingId = RecordingDisplayMapper.recordingIdFromKey(item.sourceKey) ?: return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.recordings_delete_title)
            .setMessage(R.string.recordings_delete_message)
            .setPositiveButton(R.string.wizard_delete) { _, _ ->
                deleteRecording(recordingId)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteRecording(recordingId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            val manager = TramaApplication.from(requireContext()).container.recordingManager
            manager.deleteRecording(recordingId).fold(
                onSuccess = {
                    Toast.makeText(
                        requireContext(),
                        R.string.recordings_deleted,
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onFailure = {
                    Toast.makeText(
                        requireContext(),
                        R.string.tv_recording_error,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }
    }
}
