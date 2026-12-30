package com.trama.trama.core.util

object PlotSummaryFormatter {

    private const val MIN_FIRST_SEGMENT_CHARS = 50

    fun summarize(plot: String?): String {
        val text = plot?.trim().orEmpty()
        if (text.isEmpty()) return ""

        val firstDot = text.indexOf('.')
        if (firstDot == -1) return text

        val throughFirst = text.substring(0, firstDot + 1).trim()
        if (throughFirst.length >= MIN_FIRST_SEGMENT_CHARS) return throughFirst

        val secondDot = text.indexOf('.', firstDot + 1)
        return when {
            secondDot != -1 -> text.substring(0, secondDot + 1).trim()
            else -> text.trim()
        }
    }
}
