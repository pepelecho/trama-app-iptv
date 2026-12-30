package com.trama.trama.ui.fragments

import com.trama.trama.ui.common.TopBarScrim
import com.trama.trama.R
import com.trama.trama.databinding.FragmentSeriesBinding
import com.trama.trama.ui.catalog.CatalogBrowseFragmentSetup
import com.trama.trama.ui.catalog.CatalogBrowseHelper
import com.trama.trama.ui.catalog.model.CatalogKind

class SeriesFragment : BaseFragment<FragmentSeriesBinding>(FragmentSeriesBinding::inflate) {

    private var browseHelper: CatalogBrowseHelper? = null

    override fun initComponents() {
        TopBarScrim.bind(this, binding.categoryList)
        browseHelper = CatalogBrowseFragmentSetup.setup(
            fragment = this,
            kind = CatalogKind.SERIES,
            listView = binding.categoryList,
            loadingIndicator = binding.loadingIndicator,
            emptyView = binding.emptyCatalogMessage,
            emptyMessage = getString(R.string.catalog_empty)
        )
    }

    override fun onResume() {
        super.onResume()
        browseHelper?.onResume()
    }

    override fun onDestroyView() {
        browseHelper?.destroy()
        browseHelper = null
        super.onDestroyView()
    }
}
