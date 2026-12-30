package com.trama.trama.ui.androidtv.options

import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.settings.ConfigViewModel
import com.trama.trama.ui.fragments.settings.ExternalPlayerOptions
import com.trama.trama.ui.fragments.settings.GuideDoubleClickOptions
import com.trama.trama.ui.fragments.settings.LiveReconnectAttemptsOptions
import com.trama.trama.ui.fragments.settings.NextEpisodePromptOptions
import com.trama.trama.ui.fragments.settings.PlaybackAudioDecoderOptions
import com.trama.trama.ui.fragments.settings.PlaybackBufferOptions
import com.trama.trama.ui.fragments.settings.PlaybackDecoderOptions
import com.trama.trama.ui.fragments.settings.PlayerEngineOptions
import com.trama.trama.ui.fragments.settings.VideoRenderEngineOptions

/**
 * Opciones de reproducción TV.
 * Misma lógica que [com.trama.trama.ui.fragments.settings.PlaybackSettingsFragment],
 * presentación con filas TV + [TvSettingsChoiceDialog]. No modifica UI móvil.
 */
class TvOptionsPlaybackSection(
    private val host: Fragment,
    private val onRowsChanged: (TvOptionsFocus.FocusMemo?, TvOptionsFocus.FocusPolicy) -> Unit = { _, _ -> }
) {

    private val viewModel: ConfigViewModel by lazy {
        val container = host.requireAppContainer()
        ViewModelProvider(host, container.configViewModelFactory())[ConfigViewModel::class.java]
    }

    private var displayedConfig: AppConfig? = null
    private var observing = false
    private var forceUiSync = false

    private var playerEngineRow: View? = null
    private var bufferRow: View? = null
    private var videoDecoderRow: View? = null
    private var audioDecoderRow: View? = null
    private var renderRow: View? = null
    private var externalPlayerRow: View? = null
    private var keepScreenOnToggle: TvOptionsToggleHandle? = null
    private var autoRetryToggle: TvOptionsToggleHandle? = null
    private var retryAttemptsRow: View? = null
    private var nextEpisodePromptRow: View? = null
    private var guideDoubleClickRow: View? = null

    fun bind(rows: LinearLayout) {
        rows.removeAllViews()
        forceUiSync = true
        val ctx = host.requireContext()

        playerEngineRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_engine),
            tag = "playback:engine",
            onActivate = {
                showChoice(
                    titleRes = R.string.playback_engine,
                    labels = PlayerEngineOptions.labels(ctx)
                ) { viewModel.setPlayerEngineType(PlayerEngineOptions.modeAt(it)) }
            }
        )
        bufferRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_buffer_mode),
            tag = "playback:buffer",
            onActivate = {
                showChoice(
                    titleRes = R.string.playback_buffer_mode,
                    labels = PlaybackBufferOptions.labels(ctx)
                ) { viewModel.setPlaybackBufferMode(PlaybackBufferOptions.modeAt(it)) }
            }
        )
        videoDecoderRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_decoder_mode),
            tag = "playback:video_decoder",
            onActivate = {
                val defaultMode = PlaybackPlatformDefaults.ANDROID_TV.videoDecoderMode
                // Las 3 opciones para los dos motores. En TV, "Media3 + Software" se resuelve al
                // decoder SW propio de Media3 (sin nuestro FFmpeg de vídeo) en EngineDecodePolicy.
                showChoice(
                    titleRes = R.string.playback_decoder_mode,
                    labels = PlaybackDecoderOptions.labels(ctx, defaultMode)
                ) {
                    viewModel.setVideoDecoderMode(
                        PlaybackDecoderOptions.modeAt(it, defaultMode)
                    )
                }
            }
        )
        audioDecoderRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_audio_decoder_mode),
            tag = "playback:audio_decoder",
            onActivate = {
                val defaultMode = PlaybackPlatformDefaults.ANDROID_TV.audioDecoderMode
                showChoice(
                    titleRes = R.string.playback_audio_decoder_mode,
                    labels = PlaybackAudioDecoderOptions.labels(ctx, defaultMode)
                ) { viewModel.setAudioDecoderMode(PlaybackAudioDecoderOptions.modeAt(it, defaultMode)) }
            }
        )
        renderRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_render_engine),
            tag = "playback:render",
            onActivate = {
                showChoice(
                    titleRes = R.string.playback_render_engine,
                    labels = VideoRenderEngineOptions.labels(ctx)
                ) { viewModel.setVideoRenderEngine(VideoRenderEngineOptions.modeAt(it)) }
            }
        )
        externalPlayerRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_external_player),
            tag = "playback:external",
            onActivate = {
                showChoice(
                    titleRes = R.string.playback_external_player,
                    labels = ExternalPlayerOptions.labels(ctx)
                ) { viewModel.setExternalPlayerMode(ExternalPlayerOptions.modeAt(it)) }
            }
        )

        keepScreenOnToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.playback_keep_screen_on),
            subtitle = ctx.getString(R.string.playback_keep_screen_on_sub),
            initiallyOn = displayedConfig?.keepScreenOn == true,
            onToggle = { checked ->
                if (displayedConfig?.keepScreenOn == checked) return@toggleRow
                viewModel.setKeepScreenOn(checked)
            }
        )
        keepScreenOnToggle!!.view.tag = "playback:keep_screen_on"
        rows.addView(keepScreenOnToggle!!.view)

        autoRetryToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.playback_auto_retry),
            subtitle = ctx.getString(R.string.playback_auto_retry_sub),
            initiallyOn = displayedConfig?.autoRetryChannels == true,
            onToggle = { checked ->
                if (displayedConfig?.autoRetryChannels == checked) return@toggleRow
                viewModel.setAutoRetryChannels(checked)
                updateRetryAttemptsVisibility(checked)
            }
        )
        autoRetryToggle!!.view.tag = "playback:auto_retry"
        rows.addView(autoRetryToggle!!.view)

        retryAttemptsRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_retry_attempts),
            subtitle = ctx.getString(R.string.playback_retry_attempts_sub),
            tag = "playback:retry_attempts",
            onActivate = {
                showChoice(
                    titleRes = R.string.playback_retry_attempts,
                    labels = LiveReconnectAttemptsOptions.labels(ctx)
                ) { viewModel.setLiveReconnectMaxAttempts(LiveReconnectAttemptsOptions.attemptsAt(it)) }
            }
        )
        updateRetryAttemptsVisibility(displayedConfig?.autoRetryChannels == true)

        nextEpisodePromptRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_next_episode_prompt),
            subtitle = ctx.getString(R.string.playback_next_episode_prompt_sub),
            tag = "playback:next_episode_prompt",
            onActivate = {
                showChoice(
                    titleRes = R.string.playback_next_episode_prompt,
                    labels = NextEpisodePromptOptions.labels(ctx)
                ) { viewModel.setNextEpisodePromptSeconds(NextEpisodePromptOptions.secondsAt(it)) }
            }
        )

        rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.playback_section_guide_tv)))
        guideDoubleClickRow = choiceRow(
            rows = rows,
            title = ctx.getString(R.string.playback_guide_double_click),
            subtitle = ctx.getString(R.string.playback_guide_double_click_sub),
            tag = "playback:guide_double_click",
            onActivate = {
                showChoice(
                    titleRes = R.string.playback_guide_double_click,
                    labels = GuideDoubleClickOptions.labels(ctx)
                ) { viewModel.setGuideDoubleClickAction(GuideDoubleClickOptions.actionAt(it)) }
            }
        )

        ensureObserving()
        displayedConfig?.let { applyConfig(it) }
            ?: viewModel.config.value?.let { applyConfig(it) }
    }

    fun onDestroyView() {
        playerEngineRow = null
        bufferRow = null
        videoDecoderRow = null
        audioDecoderRow = null
        renderRow = null
        externalPlayerRow = null
        keepScreenOnToggle = null
        autoRetryToggle = null
        retryAttemptsRow = null
        nextEpisodePromptRow = null
        guideDoubleClickRow = null
    }

    private fun choiceRow(
        rows: LinearLayout,
        title: CharSequence,
        subtitle: CharSequence? = null,
        tag: String,
        onActivate: () -> Unit
    ): View {
        val row = TvOptionsRows.actionRow(
            parent = rows,
            title = title,
            subtitle = subtitle,
            trailing = "—",
            showChevron = true,
            onActivate = onActivate
        )
        row.tag = tag
        rows.addView(row)
        return row
    }

    private fun showChoice(
        titleRes: Int,
        labels: List<String>,
        onSelected: (Int) -> Unit
    ) {
        TvSettingsChoiceDialog.show(
            context = host.requireContext(),
            title = host.getString(titleRes),
            options = labels,
            onSelected = onSelected
        )
    }

    private fun ensureObserving() {
        if (observing) return
        observing = true
        viewModel.config.observe(host.viewLifecycleOwner) { config ->
            applyConfig(config)
        }
    }

    private fun applyConfig(config: AppConfig) {
        if (!forceUiSync && displayedConfig == config) return
        forceUiSync = false
        displayedConfig = config
        val ctx = host.requireContext()

        playerEngineRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                PlayerEngineOptions.labels(ctx)[PlayerEngineOptions.indexOf(config.playerEngineType)]
            )
            TvOptionsRows.updateSubtitle(it, ctx.getString(engineDescription(config.playerEngineType)))
        }
        bufferRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                PlaybackBufferOptions.labels(ctx)[PlaybackBufferOptions.indexOf(config.playbackBufferMode)]
            )
            TvOptionsRows.updateSubtitle(it, ctx.getString(bufferDescription(config.playbackBufferMode)))
        }
        videoDecoderRow?.let {
            val defaultMode = PlaybackPlatformDefaults.ANDROID_TV.videoDecoderMode
            val decoderLabels = PlaybackDecoderOptions.labels(ctx, defaultMode)
            TvOptionsRows.updateTrailing(
                it,
                decoderLabels[
                    PlaybackDecoderOptions.indexOf(config.videoDecoderMode, defaultMode)
                ]
            )
            TvOptionsRows.updateSubtitle(it, ctx.getString(decoderDescription(config.videoDecoderMode)))
        }
        audioDecoderRow?.let {
            val defaultMode = PlaybackPlatformDefaults.ANDROID_TV.audioDecoderMode
            val audioLabels = PlaybackAudioDecoderOptions.labels(ctx, defaultMode)
            TvOptionsRows.updateTrailing(
                it,
                audioLabels[PlaybackAudioDecoderOptions.indexOf(config.audioDecoderMode, defaultMode)]
            )
            TvOptionsRows.updateSubtitle(
                it,
                ctx.getString(audioDecoderDescription(config.audioDecoderMode))
            )
        }
        renderRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                VideoRenderEngineOptions.labels(ctx)[VideoRenderEngineOptions.indexOf(config.videoRenderEngine)]
            )
            TvOptionsRows.updateSubtitle(it, ctx.getString(renderDescription(config.videoRenderEngine)))
        }
        externalPlayerRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                ExternalPlayerOptions.labels(ctx)[ExternalPlayerOptions.indexOf(config.externalPlayerMode)]
            )
            TvOptionsRows.updateSubtitle(
                it,
                ctx.getString(externalPlayerDescription(config.externalPlayerMode))
            )
        }
        keepScreenOnToggle?.setChecked(config.keepScreenOn)
        autoRetryToggle?.setChecked(config.autoRetryChannels)
        guideDoubleClickRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                GuideDoubleClickOptions.labels(ctx)[GuideDoubleClickOptions.indexOf(config.guideDoubleClickAction)]
            )
        }
        retryAttemptsRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                LiveReconnectAttemptsOptions.labels(ctx)[
                    LiveReconnectAttemptsOptions.indexOf(config.liveReconnectMaxAttempts)
                ]
            )
        }
        nextEpisodePromptRow?.let {
            TvOptionsRows.updateTrailing(
                it,
                NextEpisodePromptOptions.labels(ctx)[
                    NextEpisodePromptOptions.indexOf(config.nextEpisodePromptSeconds)
                ]
            )
        }
        updateRetryAttemptsVisibility(config.autoRetryChannels)
    }

    private fun updateRetryAttemptsVisibility(enabled: Boolean) {
        val row = retryAttemptsRow ?: return
        if (row.isVisible == enabled) return
        val parent = row.parent as? LinearLayout
        val memo = parent?.let { TvOptionsFocus.captureFocus(it) }
        row.isVisible = enabled
        row.isFocusable = enabled
        row.isFocusableInTouchMode = enabled
        onRowsChanged(memo, TvOptionsFocus.FocusPolicy.REFRESH)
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
