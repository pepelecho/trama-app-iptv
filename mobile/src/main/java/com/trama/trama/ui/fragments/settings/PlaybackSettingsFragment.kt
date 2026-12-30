package com.trama.trama.ui.fragments.settings

import android.view.View
import android.widget.AdapterView
import android.widget.CompoundButton
import androidx.lifecycle.ViewModelProvider
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine
import com.trama.trama.databinding.FragmentSettingsPlaybackBinding
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.fragments.BaseFragment

class PlaybackSettingsFragment :
    BaseFragment<FragmentSettingsPlaybackBinding>(
        FragmentSettingsPlaybackBinding::inflate
    ) {

    private lateinit var viewModel: ConfigViewModel
    private var suppressUiCallback = true
    private var displayedConfig: AppConfig? = null

    override fun initComponents() {
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.configViewModelFactory()
        )[ConfigViewModel::class.java]
    }

    override fun initUi() {
        SpinnerHelper.setItems(requireContext(), binding.spPlayerEngine, PlayerEngineOptions.labels(requireContext()))
        SpinnerHelper.setItems(requireContext(), binding.spBufferMode, PlaybackBufferOptions.labels(requireContext()))
        SpinnerHelper.setItems(requireContext(), binding.spDecoderMode, PlaybackDecoderOptions.labels(requireContext()))
        SpinnerHelper.setItems(requireContext(), binding.spAudioDecoderMode, PlaybackAudioDecoderOptions.labels(requireContext()))
        SpinnerHelper.setItems(requireContext(), binding.spRenderEngine, VideoRenderEngineOptions.labels(requireContext()))
        SpinnerHelper.setItems(requireContext(), binding.spExternalPlayer, ExternalPlayerOptions.labels(requireContext()))
        SpinnerHelper.setItems(requireContext(), binding.spRetryAttempts, LiveReconnectAttemptsOptions.labels(requireContext()))
        SpinnerHelper.setItems(requireContext(), binding.spNextEpisodePrompt, NextEpisodePromptOptions.labels(requireContext()))
    }

    override fun initListeners() {
        viewModel.config.observe(viewLifecycleOwner) { config ->
            applyConfig(config)
        }
    }

    private fun applyConfig(config: AppConfig) {
        val current = displayedConfig
        if (current == config) return

        suppressUiCallback = true
        clearSpinnerListeners()

        setSpinnerSelection(binding.spPlayerEngine, PlayerEngineOptions.indexOf(config.playerEngineType))
        setSpinnerSelection(binding.spBufferMode, PlaybackBufferOptions.indexOf(config.playbackBufferMode))
        setSpinnerSelection(binding.spDecoderMode, PlaybackDecoderOptions.indexOf(config.videoDecoderMode))
        setSpinnerSelection(binding.spAudioDecoderMode, PlaybackAudioDecoderOptions.indexOf(config.audioDecoderMode))
        setSpinnerSelection(binding.spRenderEngine, VideoRenderEngineOptions.indexOf(config.videoRenderEngine))
        setSpinnerSelection(binding.spExternalPlayer, ExternalPlayerOptions.indexOf(config.externalPlayerMode))
        setSpinnerSelection(binding.spRetryAttempts, LiveReconnectAttemptsOptions.indexOf(config.liveReconnectMaxAttempts))
        setSpinnerSelection(binding.spNextEpisodePrompt, NextEpisodePromptOptions.indexOf(config.nextEpisodePromptSeconds))

        binding.tvPlayerEngineDescription.setText(engineDescription(config.playerEngineType))
        binding.tvBufferModeDescription.setText(bufferDescription(config.playbackBufferMode))
        binding.tvDecoderModeDescription.setText(decoderDescription(config.videoDecoderMode))
        binding.tvAudioDecoderModeDescription.setText(audioDecoderDescription(config.audioDecoderMode))
        binding.tvRenderEngineDescription.setText(renderDescription(config.videoRenderEngine))
        binding.tvExternalPlayerDescription.setText(externalPlayerDescription(config.externalPlayerMode))

        binding.switchKeepScreenOn.setOnCheckedChangeListener(null)
        binding.switchAutoRetry.setOnCheckedChangeListener(null)
        binding.switchDisableChannelOptionsEditor.setOnCheckedChangeListener(null)
        binding.switchKeepScreenOn.isChecked = config.keepScreenOn
        binding.switchAutoRetry.isChecked = config.autoRetryChannels
        binding.switchDisableChannelOptionsEditor.isChecked = config.disableChannelOptionsEditor
        updateRetryAttemptsVisibility(config.autoRetryChannels)

        attachInteractionListeners()

        binding.root.post {
            displayedConfig = config
            suppressUiCallback = false
        }
    }

    private fun attachInteractionListeners() {
        binding.spPlayerEngine.onItemSelectedListener = spinnerListener { viewModel.setPlayerEngineType(PlayerEngineOptions.modeAt(it)) }
        binding.spBufferMode.onItemSelectedListener = spinnerListener { viewModel.setPlaybackBufferMode(PlaybackBufferOptions.modeAt(it)) }
        binding.spDecoderMode.onItemSelectedListener = spinnerListener { viewModel.setVideoDecoderMode(PlaybackDecoderOptions.modeAt(it)) }
        binding.spAudioDecoderMode.onItemSelectedListener = spinnerListener { viewModel.setAudioDecoderMode(PlaybackAudioDecoderOptions.modeAt(it)) }
        binding.spRenderEngine.onItemSelectedListener = spinnerListener { viewModel.setVideoRenderEngine(VideoRenderEngineOptions.modeAt(it)) }
        binding.spExternalPlayer.onItemSelectedListener = spinnerListener { viewModel.setExternalPlayerMode(ExternalPlayerOptions.modeAt(it)) }
        binding.spRetryAttempts.onItemSelectedListener = spinnerListener { viewModel.setLiveReconnectMaxAttempts(LiveReconnectAttemptsOptions.attemptsAt(it)) }
        binding.spNextEpisodePrompt.onItemSelectedListener = spinnerListener { viewModel.setNextEpisodePromptSeconds(NextEpisodePromptOptions.secondsAt(it)) }
        binding.switchKeepScreenOn.setOnCheckedChangeListener(booleanListener { viewModel.setKeepScreenOn(it) })
        binding.switchAutoRetry.setOnCheckedChangeListener(booleanListener { checked ->
            viewModel.setAutoRetryChannels(checked)
            updateRetryAttemptsVisibility(checked)
        })
        binding.switchDisableChannelOptionsEditor.setOnCheckedChangeListener(booleanListener { viewModel.setDisableChannelOptionsEditor(it) })
    }

    private fun updateRetryAttemptsVisibility(enabled: Boolean) {
        binding.itemRetryAttempts.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun clearSpinnerListeners() {
        binding.spPlayerEngine.onItemSelectedListener = null
        binding.spBufferMode.onItemSelectedListener = null
        binding.spDecoderMode.onItemSelectedListener = null
        binding.spAudioDecoderMode.onItemSelectedListener = null
        binding.spRenderEngine.onItemSelectedListener = null
        binding.spExternalPlayer.onItemSelectedListener = null
        binding.spRetryAttempts.onItemSelectedListener = null
        binding.spNextEpisodePrompt.onItemSelectedListener = null
    }

    private fun setSpinnerSelection(spinner: android.widget.Spinner, index: Int) {
        if (spinner.selectedItemPosition != index) {
            spinner.setSelection(index, false)
        }
    }

    private fun spinnerListener(onSelected: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            if (suppressUiCallback) return
            onSelected(position)
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }

    private fun booleanListener(onChanged: (Boolean) -> Unit) =
        CompoundButton.OnCheckedChangeListener { _, isChecked ->
            if (suppressUiCallback) return@OnCheckedChangeListener
            onChanged(isChecked)
        }

    private fun engineDescription(mode: PlayerEngineType): Int = when (mode) {
        PlayerEngineType.LIBVLC -> R.string.playback_engine_libvlc_sub
        PlayerEngineType.MEDIA3 -> R.string.playback_engine_media3_sub
    }

    private fun bufferDescription(mode: PlaybackBufferMode): Int = when (mode) {
        PlaybackBufferMode.NONE -> R.string.playback_buffer_none_sub
        PlaybackBufferMode.SMALL -> R.string.playback_buffer_small_sub
        PlaybackBufferMode.MEDIUM -> R.string.playback_buffer_medium_sub
        PlaybackBufferMode.LARGE -> R.string.playback_buffer_large_sub
        PlaybackBufferMode.VERY_LARGE -> R.string.playback_buffer_very_large_sub
    }

    private fun decoderDescription(mode: VideoDecoderMode): Int = when (mode) {
        VideoDecoderMode.AUTO -> R.string.playback_decoder_auto_sub
        VideoDecoderMode.HARDWARE -> R.string.playback_decoder_hardware_sub
        VideoDecoderMode.SOFTWARE -> R.string.playback_decoder_software_sub
    }

    private fun audioDecoderDescription(mode: AudioDecoderMode): Int = when (mode) {
        AudioDecoderMode.AUTO -> R.string.playback_audio_decoder_auto_sub
        AudioDecoderMode.HARDWARE -> R.string.playback_audio_decoder_hardware_sub
        AudioDecoderMode.SOFTWARE -> R.string.playback_audio_decoder_software_sub
    }

    private fun renderDescription(mode: VideoRenderEngine): Int = when (mode) {
        VideoRenderEngine.SURFACE_VIEW -> R.string.playback_render_surface_sub
        VideoRenderEngine.TEXTURE_VIEW -> R.string.playback_render_texture_sub
    }

    private fun externalPlayerDescription(mode: ExternalPlayerMode): Int = when (mode) {
        ExternalPlayerMode.YES -> R.string.playback_external_yes_sub
        ExternalPlayerMode.NO -> R.string.playback_external_no_sub
        ExternalPlayerMode.VOD_ONLY -> R.string.playback_external_vod_only_sub
        ExternalPlayerMode.TV_ONLY -> R.string.playback_external_tv_only_sub
    }
}
