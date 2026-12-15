package com.focrypt.app.domain

import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

data class BlockSchedule(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val daysOfWeek: Set<DayOfWeek>,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val blockedPackages: Set<String> = emptySet(),
    val breakDurationMinutes: Int = 0,
    val breakIntervalMinutes: Int = 0,
) {
    init {
        require(id.isNotBlank()) { "Schedule id must not be blank" }
        require(startMinuteOfDay in 0 until MINUTES_PER_DAY) {
            "startMinuteOfDay must be in 0..1439, got $startMinuteOfDay"
        }
        require(endMinuteOfDay in 0 until MINUTES_PER_DAY) {
            "endMinuteOfDay must be in 0..1439, got $endMinuteOfDay"
        }
        require(breakDurationMinutes >= 0 && breakIntervalMinutes >= 0) {
            "Break settings must be non-negative"
        }
        if (breakDurationMinutes > 0 || breakIntervalMinutes > 0) {
            require(breakDurationMinutes in 1..MAX_BREAK_DURATION_MINUTES) {
                "breakDurationMinutes must be in 1..$MAX_BREAK_DURATION_MINUTES, got $breakDurationMinutes"
            }
            require(breakIntervalMinutes in 1..MAX_BREAK_INTERVAL_MINUTES) {
                "breakIntervalMinutes must be in 1..$MAX_BREAK_INTERVAL_MINUTES, got $breakIntervalMinutes"
            }
        }
    }

    val isOvernight: Boolean
        get() = startMinuteOfDay > endMinuteOfDay

    val isAllDay: Boolean
        get() = startMinuteOfDay == endMinuteOfDay

    val hasBreaksEnabled: Boolean
        get() = breakDurationMinutes > 0 && breakIntervalMinutes > 0

    fun formatBreakRule(): String? {
        return if (hasBreaksEnabled) {
            "${breakDurationMinutes}m break every ${breakIntervalMinutes}m"
        } else {
            null
        }
    }

    fun formatRange(): String {
        if (isAllDay) {
            return if (startMinuteOfDay == 0) {
                "All day"
            } else {
                "24h from ${formatTime(startMinuteOfDay)}"
            }
        }
        val base = "${formatTime(startMinuteOfDay)} – ${formatTime(endMinuteOfDay)}"
        return if (isOvernight) "$base (overnight)" else base
    }

    fun formatDays(locale: Locale = Locale.getDefault()): String {
        if (daysOfWeek.isEmpty()) return "No days"
        if (daysOfWeek.size == DayOfWeek.entries.size) return "Every day"
        if (daysOfWeek == WEEKDAYS) return "Weekdays"
        if (daysOfWeek == WEEKENDS) return "Weekends"
        return DayOfWeek.entries
            .filter { it in daysOfWeek }
            .joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
    }

    companion object {
        const val MINUTES_PER_DAY = 24 * 60
        const val MAX_BREAK_DURATION_MINUTES = 180
        const val MAX_BREAK_INTERVAL_MINUTES = 1440

        val WEEKDAYS: Set<DayOfWeek> = setOf(
            DayOfWeek.MONDAY,
            DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY,
        )

        val WEEKENDS: Set<DayOfWeek> = setOf(
            DayOfWeek.SATURDAY,
            DayOfWeek.SUNDAY,
        )

        fun formatTime(minuteOfDay: Int): String {
            require(minuteOfDay in 0 until MINUTES_PER_DAY) {
                "minuteOfDay must be in 0..1439, got $minuteOfDay"
            }
            val hours = minuteOfDay / 60
            val minutes = minuteOfDay % 60
            return "%02d:%02d".format(Locale.ROOT, hours, minutes)
        }
    }
}
