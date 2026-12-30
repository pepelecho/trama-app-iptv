package com.trama.trama.ui.home

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object HomeLiveTimeFormatter {

    private fun timeFormat() = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun formatRange(startTime: Long, endTime: Long): String {
        return "${timeFormat().format(Date(startTime))} - ${timeFormat().format(Date(endTime))}"
    }
}
