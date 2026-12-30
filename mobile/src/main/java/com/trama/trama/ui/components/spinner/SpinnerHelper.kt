package com.trama.trama.ui.components.spinner

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.ViewCompat
import com.trama.trama.R

object SpinnerHelper {

    enum class Theme {
        DARK,
        GRAY
    }

    fun setItems(
        context: Context,
        spinner: Spinner,
        items: List<String>,
        theme: Theme = Theme.DARK
    ) {
        val itemLayout = when (theme) {
            Theme.DARK -> R.layout.spinner_item_dark
            Theme.GRAY -> R.layout.spinner_item_gray
        }
        val dropdownLayout = when (theme) {
            Theme.DARK -> R.layout.spinner_dropdown_item_dark
            Theme.GRAY -> R.layout.spinner_dropdown_item_gray
        }

        val adapter = ArrayAdapter(context, itemLayout, items)
        adapter.setDropDownViewResource(dropdownLayout)
        spinner.adapter = adapter

        if (theme == Theme.DARK) {
            spinner.setPopupBackgroundDrawable(
                AppCompatResources.getDrawable(context, R.drawable.spinner_dropdown_background)
            )
        }

        spinner.setBackgroundResource(android.R.color.transparent)
        ViewCompat.setBackgroundTintList(spinner, null)
        spinner.minimumHeight =
            context.resources.getDimensionPixelSize(R.dimen.form_input_min_height)
    }
}
