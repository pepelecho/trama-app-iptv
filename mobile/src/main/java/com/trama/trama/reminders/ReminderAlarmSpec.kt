package com.trama.trama.reminders

enum class ReminderKind {
    TV_PROGRAM,
    SPORTS_EVENT
}

data class ReminderAlarmSpec(
    val itemKey: String,
    val kind: ReminderKind,
    val fireAtMs: Long,
    val title: String,
    val body: String
)
