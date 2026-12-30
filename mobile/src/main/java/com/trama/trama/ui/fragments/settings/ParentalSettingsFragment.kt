package com.trama.trama.ui.fragments.settings

import android.view.View
import android.widget.AdapterView
import android.widget.CompoundButton
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.databinding.FragmentSettingsParentalBinding
import com.trama.trama.parental.ParentalControlSession
import com.trama.trama.parental.ParentalPinDialog
import com.trama.trama.parental.ParentalPinValidator
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.fragments.BaseFragment
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ParentalSettingsFragment :
    BaseFragment<FragmentSettingsParentalBinding>(FragmentSettingsParentalBinding::inflate) {

    private lateinit var configViewModel: ConfigViewModel
    private lateinit var viewModel: ParentalSettingsViewModel
    private lateinit var channelsCategoryAdapter: SportsChannelsCategoryAdapter

    private var suppressUiCallback = false
    private var displayedConfig: AppConfig? = null
    private var pendingChannelSelectionSave = false
    private var channelSelectionSaveJob: Job? = null
    private var channelsSectionExpanded = false

    override fun initComponents() {
        val container = requireAppContainer()
        configViewModel = ViewModelProvider(
            this,
            container.configViewModelFactory()
        )[ConfigViewModel::class.java]
        viewModel = ViewModelProvider(
            this,
            container.parentalSettingsViewModelFactory()
        )[ParentalSettingsViewModel::class.java]

        channelsCategoryAdapter = SportsChannelsCategoryAdapter {
            pendingChannelSelectionSave = true
            channelSelectionSaveJob?.cancel()
            channelSelectionSaveJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(400)
                runCatching {
                    viewModel.saveChannelSelection(channelsCategoryAdapter.currentSelection())
                }
                pendingChannelSelectionSave = false
            }
        }

        binding.rvParentalChannels.layoutManager = LinearLayoutManager(requireContext())
        binding.rvParentalChannels.adapter = channelsCategoryAdapter

        // "Volver a pedir el PIN cuando": misma lista y orden que en TV (ParentalPinRepeatOptions).
        SpinnerHelper.setItems(requireContext(), binding.spParentalPinRepeat, ParentalPinRepeatOptions.labels(requireContext()))
    }

    override fun initUi() {
        updatePinStatus(null)
    }

    override fun initListeners() {
        configViewModel.config.observe(viewLifecycleOwner) { config ->
            applyConfig(config)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    if (state.isLoading || pendingChannelSelectionSave) return@collect
                    applyChannelCategories(state.channelCategories, state.channelSelection)
                }
            }
        }

        binding.switchParentalEnabled.setOnCheckedChangeListener(booleanListener { checked ->
            if (displayedConfig?.parentalControlEnabled == checked) return@booleanListener
            if (checked) {
                enableParentalControl()
            } else {
                configViewModel.setParentalControlEnabled(false)
                ParentalControlSession.reset()
            }
        })

        binding.switchParentalProtectChannels.setOnCheckedChangeListener(booleanListener { checked ->
            if (displayedConfig?.parentalProtectChannels == checked) return@booleanListener
            configViewModel.setParentalProtectChannels(checked)
        })

        binding.switchParentalProtectOptions.setOnCheckedChangeListener(booleanListener { checked ->
            if (displayedConfig?.parentalProtectOptions == checked) return@booleanListener
            configViewModel.setParentalProtectOptions(checked)
        })

        binding.spParentalPinRepeat.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressUiCallback) return
                val mode = ParentalPinRepeatOptions.modeAt(position)
                if (displayedConfig?.parentalPinRepeatMode == mode) return
                configViewModel.setParentalPinRepeatMode(mode)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.btnSetParentalPin.setOnClickListener { startPinSetupFlow() }

        binding.headerParentalChannelsSection.setOnClickListener {
            channelsSectionExpanded = !channelsSectionExpanded
            updateChannelsSectionVisibility()
        }
    }

    private fun enableParentalControl() {
        val config = displayedConfig
        if (config != null && ParentalPinValidator.isValid(config.parentalPin)) {
            configViewModel.setParentalControlEnabled(true)
            return
        }

        suppressUiCallback = true
        binding.switchParentalEnabled.isChecked = false
        suppressUiCallback = false

        ParentalPinDialog.showSetup(requireActivity(), onSuccess = { pin ->
            configViewModel.setParentalPin(pin)
            configViewModel.setParentalControlEnabled(true)
            ParentalControlSession.reset()
        })
    }

    private fun startPinSetupFlow() {
        val storedPin = displayedConfig?.parentalPin
        if (ParentalPinValidator.isValid(storedPin)) {
            ParentalPinDialog.showVerify(
                activity = requireActivity(),
                storedPin = storedPin!!,
                message = getString(R.string.parental_pin_change_verify_message),
                onSuccess = { showPinSetupDialog() }
            )
        } else {
            showPinSetupDialog()
        }
    }

    private fun showPinSetupDialog() {
        ParentalPinDialog.showSetup(requireActivity(), onSuccess = { pin ->
            configViewModel.setParentalPin(pin)
            ParentalControlSession.reset()
        })
    }

    private fun applyConfig(config: AppConfig) {
        if (displayedConfig != null &&
            displayedConfig!!.parentalControlEnabled == config.parentalControlEnabled &&
            displayedConfig!!.parentalPin == config.parentalPin &&
            displayedConfig!!.parentalProtectChannels == config.parentalProtectChannels &&
            displayedConfig!!.parentalProtectOptions == config.parentalProtectOptions &&
            displayedConfig!!.parentalPinRepeatMode == config.parentalPinRepeatMode
        ) {
            return
        }

        suppressUiCallback = true
        binding.switchParentalEnabled.isChecked = config.parentalControlEnabled
        binding.switchParentalProtectChannels.isChecked = config.parentalProtectChannels
        binding.switchParentalProtectOptions.isChecked = config.parentalProtectOptions
        binding.switchParentalProtectChannels.isEnabled = config.parentalControlEnabled
        binding.switchParentalProtectOptions.isEnabled = config.parentalControlEnabled
        binding.spParentalPinRepeat.setSelection(ParentalPinRepeatOptions.indexOf(config.parentalPinRepeatMode), false)
        binding.spParentalPinRepeat.isEnabled = config.parentalControlEnabled
        binding.btnSetParentalPin.isEnabled = true
        updatePinStatus(config)
        // Spinner.setSelection puede disparar onItemSelected en un frame posterior (ver
        // settings-spinner crash): el supresor se levanta después de ese frame, igual que en
        // GeneralSettingsFragment.
        binding.spParentalPinRepeat.post { suppressUiCallback = false }
        displayedConfig = config
    }

    private fun updatePinStatus(config: AppConfig?) {
        val hasPin = ParentalPinValidator.isValid(config?.parentalPin)
        binding.tvParentalPinStatus.setText(
            if (hasPin) R.string.parental_settings_pin_configured
            else R.string.parental_settings_pin_not_configured
        )
        binding.btnSetParentalPin.setText(
            if (hasPin) R.string.parental_settings_change_pin
            else R.string.parental_settings_set_pin
        )
    }

    private fun applyChannelCategories(
        categories: List<com.trama.trama.data.model.sports.SportsChannelCategoryOption>,
        selection: com.trama.trama.data.model.sports.SportsChannelSelection
    ) {
        val empty = categories.isEmpty()
        binding.tvParentalChannelsEmpty.isVisible = empty
        binding.rvParentalChannels.isVisible = !empty
        if (empty) {
            binding.tvParentalChannelsEmpty.setText(R.string.parental_settings_channels_empty)
        } else {
            channelsCategoryAdapter.submit(categories, selection)
        }
    }

    private fun updateChannelsSectionVisibility() {
        binding.contentParentalChannelsSection.isVisible = channelsSectionExpanded
        binding.iconParentalChannelsAccordion.setImageResource(
            if (channelsSectionExpanded) R.drawable.ic_arrow_down else R.drawable.ic_arrow_right
        )
    }

    private fun booleanListener(
        onChanged: (Boolean) -> Unit
    ): CompoundButton.OnCheckedChangeListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        if (suppressUiCallback) return@OnCheckedChangeListener
        onChanged(checked)
    }
}
