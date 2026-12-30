package com.trama.trama.ui.fragments

import com.trama.trama.ui.common.TopBarScrim
import android.view.View
import android.widget.AdapterView
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.databinding.FragmentMyListBinding
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.content.MyListContentLoader
import kotlinx.coroutines.launch

class MyListFragment : BaseFragment<FragmentMyListBinding>(FragmentMyListBinding::inflate) {

    private val container by lazy {
        TramaApplication.from(requireContext().applicationContext).container
    }

    private val contentLoader by lazy {
        MyListContentLoader(
            repository = container.myListRepository,
            rowsBuilder = container.myListRowsBuilder,
            reminderManager = container.reminderManager,
            watchHistoryRepository = container.watchHistoryRepository,
            scope = viewLifecycleOwner.lifecycleScope
        )
    }

    private var selectedPosition = 0

    override fun initComponents() {
        (binding.root as? androidx.core.widget.NestedScrollView)?.let { TopBarScrim.bind(this, it) }
        // Mismo orden que en TV: lo más urgente (recordatorios) primero.
        val options = listOf(
            getString(R.string.my_list_reminders),
            getString(R.string.my_list_tv_programs),
            getString(R.string.my_list_movies),
            getString(R.string.my_list_series),
            getString(R.string.my_list_sports_events)
        )

        SpinnerHelper.setItems(
            requireContext(),
            binding.listTypeSpinner,
            options,
            SpinnerHelper.Theme.DARK
        )

        binding.listTypeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedPosition = position
                loadContent(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
                loadContent(0)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            container.myListRepository.changes().collect {
                if (isAdded) {
                    loadContent(selectedPosition)
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            container.watchHistoryRepository.changes().collect {
                if (isAdded) {
                    loadContent(selectedPosition)
                }
            }
        }

        loadContent(0)
    }

    private fun loadContent(position: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            binding.contentFrame.removeAllViews()
            val content = contentLoader.load(layoutInflater, binding.contentFrame, position)
            binding.contentFrame.addView(content)
        }
    }
}
