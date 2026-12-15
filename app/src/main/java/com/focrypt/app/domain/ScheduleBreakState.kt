package com.focrypt.app.domain

import kotlin.math.ceil

data class ScheduleBreakState(
    val activeBreakUntilEpochMs: Long = 0L,
    val lastBreakEndedAtEpochMs: Long = 0L,
)

sealed class BreakStatus {
    data object Disabled : BreakStatus()

    data class OnBreak(
        val breakUntilEpochMs: Long,
        val remainingMs: Long,
    ) : BreakStatus()

    data class Available(
        val durationMinutes: Int,
    ) : BreakStatus()

    data class Cooldown(
        val durationMinutes: Int,
        val availableAtEpochMs: Long,
        val remainingMs: Long,
    ) : BreakStatus()
}

fun formatMinutesCeil(ms: Long): String {
    if (ms <= 0L) return "0m"
    if (ms < 60_000L) return "< 1m"
    val totalMinutes = ceil(ms / 60_000.0).toLong()
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        hours > 0L && mins > 0L -> "${hours}h ${mins}m"
        hours > 0L -> "${hours}h"
        else -> "${totalMinutes}m"
    }
}
