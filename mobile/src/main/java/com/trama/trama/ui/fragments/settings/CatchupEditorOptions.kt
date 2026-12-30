package com.trama.trama.ui.fragments.settings

object CatchupEditorOptions {

    const val MIN_DURATION_DAYS = 1
    const val MAX_DURATION_DAYS = 15
    const val MAX_OFFSET_HOURS = 72
    const val MAX_OFFSET_MINUTES = 59
    const val MAX_OFFSET_SECONDS = 59

    fun durationLabels(): List<String> =
        (MIN_DURATION_DAYS..MAX_DURATION_DAYS).map { it.toString() }

    fun durationDaysAt(index: Int): Int =
        (MIN_DURATION_DAYS + index).coerceIn(MIN_DURATION_DAYS, MAX_DURATION_DAYS)

    fun durationIndexFor(days: Int): Int =
        (days.coerceIn(MIN_DURATION_DAYS, MAX_DURATION_DAYS) - MIN_DURATION_DAYS)
            .coerceIn(0, durationLabels().lastIndex)

    fun hoursLabels(): List<String> =
        (0..MAX_OFFSET_HOURS).map { it.toString() }

    fun hoursAt(index: Int): Int =
        index.coerceIn(0, MAX_OFFSET_HOURS)

    fun minutesLabels(): List<String> =
        (0..MAX_OFFSET_MINUTES).map { it.toString() }

    fun minutesAt(index: Int): Int =
        index.coerceIn(0, MAX_OFFSET_MINUTES)

    fun secondsLabels(): List<String> =
        (0..MAX_OFFSET_SECONDS).map { it.toString() }

    fun secondsAt(index: Int): Int =
        index.coerceIn(0, MAX_OFFSET_SECONDS)
}
