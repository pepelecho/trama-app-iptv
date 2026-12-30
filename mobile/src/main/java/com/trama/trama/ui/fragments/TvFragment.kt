package com.trama.trama.ui.fragments

import android.app.Dialog
import android.view.View
import android.widget.AdapterView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.databinding.FragmentTvBinding
import com.trama.trama.parental.ParentalControlEvaluator
import com.trama.trama.data.model.tv.TvGuideCategory
import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.ui.channel.ChannelOptionsDialog
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.content.TvGuideDialogHelper
import com.trama.trama.ui.content.adapter.TvGuideAdapter
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.player.PlayerExitSignal
import kotlinx.coroutines.launch

class TvFragment : BaseFragment<FragmentTvBinding>(FragmentTvBinding::inflate) {

    private lateinit var viewModel: TvViewModel
    private lateinit var guideAdapter: TvGuideAdapter
    private lateinit var listLayoutManager: LinearLayoutManager
    private var categoryIds: List<String> = emptyList()
    private var suppressSpinnerCallback = false
    private var channelDialog: Dialog? = null

    private val tvBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            channelDialog?.dismiss()
        }
    }

    override fun initComponents() {
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, tvBackCallback)

        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.tvViewModelFactory()
        )[TvViewModel::class.java]

        guideAdapter = TvGuideAdapter(
            onItemClick = { channel -> showChannelDialog(channel) },
            onItemLongClick = { channel -> onChannelOptionsLongPress(channel) }
        )

        listLayoutManager = LinearLayoutManager(requireContext())
        binding.emptyState.setMessage(getString(R.string.tv_guide_empty))
        binding.tvGuideList.apply {
            layoutManager = listLayoutManager
            adapter = guideAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(20)
            addOnScrollListener(tvScrollListener)
        }

        observeUiState()
    }

    private fun showChannelDialog(channel: TvChannel) {
        channelDialog?.dismiss()
        val siblingChannels = viewModel.uiState.value.channels
        channelDialog = TvGuideDialogHelper.show(
            requireContext(),
            channel,
            viewLifecycleOwner,
            siblingChannels,
            loadFullHistory = { viewModel.loadFullHistory(channel.id) },
            categoryId = viewModel.uiState.value.selectedCategoryId
        ).apply {
            setCancelable(true)
            setOnDismissListener {
                channelDialog = null
                tvBackCallback.isEnabled = false
            }
        }
        tvBackCallback.isEnabled = true

        if (!channel.epgLoaded) {
            viewModel.enrichChannel(channel.id)
        }
    }

    /** "Desactivar editor de opciones del canal" (Reproducción): con la opción desactivada,
     *  mantener pulsado no hace nada -- ni siquiera abre el diálogo -- hasta que se reactive.
     *  Pensado para escenarios como un hotel, donde no se quiere que el cliente pueda tocar la
     *  configuración del canal. */
    private fun onChannelOptionsLongPress(channel: TvChannel) {
        viewLifecycleOwner.lifecycleScope.launch {
            val config = requireAppContainer().configRepository.currentConfig()
            if (config.disableChannelOptionsEditor) return@launch
            ChannelOptionsDialog.show(requireContext(), channel) {
                viewModel.refreshChannelEpg(channel.id)
            }
        }
    }

    override fun initListeners() {
        binding.categorySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                if (suppressSpinnerCallback) return
                categoryIds.getOrNull(position)?.let { categoryId ->
                    viewModel.selectCategory(categoryId)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private val tvScrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (dy <= 0) return
            val lastVisible = listLayoutManager.findLastVisibleItemPosition()
            val total = guideAdapter.itemCount
            if (total > 0 && lastVisible >= total - TvGuideConstants.SCROLL_LOAD_THRESHOLD) {
                viewModel.loadMoreChannels()
            }
            requestVisibleEpgEnrichment()
        }

        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                requestVisibleEpgEnrichment()
            }
        }
    }

    private fun requestVisibleEpgEnrichment() {
        val first = listLayoutManager.findFirstVisibleItemPosition()
        val last = listLayoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return
        viewModel.enrichVisibleRange(first, last)
    }

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.loadingIndicator.visibility =
                        if (state.isLoadingGuide) View.VISIBLE else View.GONE
                    binding.loadingMoreIndicator.visibility =
                        if (state.isLoadingMore) View.VISIBLE else View.GONE

                    if (state.isEmpty) {
                        binding.emptyState.visibility = View.VISIBLE
                        binding.emptyState.setMessage(
                            getString(
                                if (state.accessError) {
                                    R.string.playlist_access_error
                                } else {
                                    R.string.tv_guide_empty
                                }
                            )
                        )
                        binding.categorySpinner.visibility = View.GONE
                        binding.tvGuideList.visibility = View.GONE
                        guideAdapter.submitChannels(emptyList())
                        return@collect
                    }

                    binding.emptyState.visibility = View.GONE
                    binding.categorySpinner.visibility = if (state.isLoadingGuide) View.GONE else View.VISIBLE
                    binding.tvGuideList.visibility = if (state.isLoadingGuide) View.GONE else View.VISIBLE

                    if (state.categories.isNotEmpty()) {
                        bindCategorySpinner(
                            categories = state.categories,
                            selectedCategoryId = state.selectedCategoryId,
                            showPlaylistLabels = state.structure?.showPlaylistLabels == true,
                            playlistNames = state.structure?.playlistNames.orEmpty()
                        )
                    }

                    val revealId = state.revealChannelId
                    guideAdapter.submitChannels(state.channels) {
                        // Último canal reproducido: la lista se mueve hasta él, arriba del todo.
                        val index = if (revealId == null) -1 else state.channels.indexOfFirst { it.id == revealId }
                        if (index >= 0) {
                            listLayoutManager.scrollToPositionWithOffset(index, 0)
                            // Un scroll programático no dispara el listener de scroll (dy == 0): se pide
                            // la EPG de las filas que quedan a la vista.
                            binding.tvGuideList.post { requestVisibleEpgEnrichment() }
                        }
                        // Se consume AQUÍ, no antes: consumirla emite otro estado, y ese nuevo envío
                        // invalida el diff asíncrono en curso y descarta este callback (la lista no se
                        // desplazaba). Si otro envío lo sustituye, ese conserva la orden y la ejecuta él.
                        if (revealId != null) viewModel.onRevealConsumed()
                    }
                    binding.tvGuideList.post { requestVisibleEpgEnrichment() }
                }
            }
        }
    }

    private fun bindCategorySpinner(
        categories: List<TvGuideCategory>,
        selectedCategoryId: String,
        showPlaylistLabels: Boolean,
        playlistNames: Map<Long, String>
    ) {
        val labels = categories.map { category ->
            formatCategorySpinnerLabel(category, showPlaylistLabels, playlistNames)
        }
        val ids = categories.map { it.id }
        if (ids == categoryIds && binding.categorySpinner.selectedItemPosition == ids.indexOf(selectedCategoryId)) {
            return
        }

        categoryIds = ids
        suppressSpinnerCallback = true
        SpinnerHelper.setItems(
            requireContext(),
            binding.categorySpinner,
            labels,
            SpinnerHelper.Theme.DARK
        )
        val index = ids.indexOf(selectedCategoryId).coerceAtLeast(0)
        binding.categorySpinner.setSelection(index)
        binding.categorySpinner.post { suppressSpinnerCallback = false }
    }

    private fun formatCategorySpinnerLabel(
        category: TvGuideCategory,
        showPlaylistLabels: Boolean,
        playlistNames: Map<Long, String>
    ): String {
        val baseName = if (category.id == TvGuideConstants.ALL_CHANNELS_ID) {
            getString(R.string.tv_all_channels)
        } else {
            category.name
        }
        if (!showPlaylistLabels ||
            category.id == TvGuideConstants.ALL_CHANNELS_ID ||
            category.playlistId == null
        ) {
            return baseName
        }
        val playlistName = playlistNames[category.playlistId]?.trim().orEmpty()
        if (playlistName.isEmpty()) return baseName
        return getString(
            R.string.tv_category_spinner_with_playlist,
            baseName,
            playlistName
        )
    }

    override fun onResume() {
        super.onResume()
        // Solo al SALIR del reproductor: grupo y posición del último canal reproducido (si está
        // bloqueado, el siguiente sin bloquear). Los candados se resuelven ANTES de alinear.
        if (PlayerExitSignal.consume()) {
            refreshParentalLocks { viewModel.alignToActiveChannel() }
        } else {
            refreshParentalLocks()
        }
    }

    /** Candados de control parental en la guía: se recalculan en cada [onResume] por si el
     *  usuario tocó Parental en otra sección (lectura de config en memoria, barata). */
    private fun refreshParentalLocks(afterApplied: () -> Unit = {}) {
        viewLifecycleOwner.lifecycleScope.launch {
            val config = requireAppContainer().configRepository.currentConfig()
            val blocked = ParentalControlEvaluator.activeBlockedChannelKeys(config)
            guideAdapter.setParentalBlockedChannelKeys(blocked)
            viewModel.setBlockedChannelKeys(blocked)
            afterApplied()
        }
    }

    override fun onDestroyView() {
        tvBackCallback.isEnabled = false
        channelDialog?.dismiss()
        channelDialog = null
        super.onDestroyView()
    }

}
