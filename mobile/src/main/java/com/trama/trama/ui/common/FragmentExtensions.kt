package com.trama.trama.ui.common

import androidx.fragment.app.Fragment
import com.trama.trama.TramaApplication
import com.trama.trama.core.di.AppContainer

fun Fragment.requireAppContainer(): AppContainer =
    TramaApplication.from(requireContext()).container
