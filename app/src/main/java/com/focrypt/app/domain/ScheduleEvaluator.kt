package com.focrypt.app.domain

import java.time.LocalTime
import java.time.ZonedDateTime

class ScheduleEvaluator {

    fun isScheduleActive(schedule: BlockSchedule, now: ZonedDateTime): Boolean {
        if (!schedule.enabled || schedule.daysOfWeek.isEmpty()) {
            return false
        }

        val today = now.dayOfWeek
        val yesterday = today.minus(1)
        val minuteOfDay = now.hour * 60 + now.minute
        val start = schedule.startMinuteOfDay
        val end = schedule.endMinuteOfDay

        return when {
            start < end -> {
                today in schedule.daysOfWeek && minuteOfDay >= start && minuteOfDay < end
            }
            start > end -> {
                (today in schedule.daysOfWeek && minuteOfDay >= start) ||
                    (yesterday in schedule.daysOfWeek && minuteOfDay < end)
            }
            else -> {
                if (start == 0) {
                    today in schedule.daysOfWeek
                } else {
                    (today in schedule.daysOfWeek && minuteOfDay >= start) ||
                        (yesterday in schedule.daysOfWeek && minuteOfDay < end)
                }
            }
        }
    }

    fun currentWindowStart(schedule: BlockSchedule, now: ZonedDateTime): ZonedDateTime? {
        if (!isScheduleActive(schedule, now)) {
            return null
        }

        val today = now.dayOfWeek
        val minuteOfDay = now.hour * 60 + now.minute
        val start = schedule.startMinuteOfDay
        val end = schedule.endMinuteOfDay
        val startTime = LocalTime.of(start / 60, start % 60)

        val startDate = when {
            start < end -> now.toLocalDate()
            start > end -> {
                if (today in schedule.daysOfWeek && minuteOfDay >= start) {
                    now.toLocalDate()
                } else {
                    now.toLocalDate().minusDays(1)
                }
            }
            else -> {
                if (start == 0 || (today in schedule.daysOfWeek && minuteOfDay >= start)) {
                    now.toLocalDate()
                } else {
                    now.toLocalDate().minusDays(1)
                }
            }
        }

        return ZonedDateTime.of(startDate, startTime, now.zone)
    }

    fun activeSchedules(schedules: List<BlockSchedule>, now: ZonedDateTime): List<BlockSchedule> {
        if (schedules.isEmpty()) return emptyList()
        return schedules.filter { isScheduleActive(it, now) }
    }

    fun isAnyScheduleActive(schedules: List<BlockSchedule>, now: ZonedDateTime): Boolean {
        return schedules.any { isScheduleActive(it, now) }
    }

    /**
     * Returns the earliest future start instant for [schedule] strictly after [now],
     * scanning up to 7 days ahead. Returns null if disabled or no days are selected.
     */
    fun nextStartInstant(schedule: BlockSchedule, now: ZonedDateTime): ZonedDateTime? {
        if (!schedule.enabled || schedule.daysOfWeek.isEmpty()) {
            return null
        }
        val baseDate = now.toLocalDate()
        val startTime = LocalTime.of(
            schedule.startMinuteOfDay / 60,
            schedule.startMinuteOfDay % 60,
        )
        for (offset in 0L..7L) {
            val candidateDate = baseDate.plusDays(offset)
            if (candidateDate.dayOfWeek !in schedule.daysOfWeek) continue
            val candidate = ZonedDateTime.of(candidateDate, startTime, now.zone)
            if (candidate.isAfter(now)) {
                return candidate
            }
        }
        return null
    }

    /**
     * Returns the earliest future schedule-start instant across enabled schedules with apps,
     * scanning up to 7 days ahead from [now].
     */
    fun nextBoundaryInstant(schedules: List<BlockSchedule>, now: ZonedDateTime): ZonedDateTime? {
        if (schedules.isEmpty()) return null
        var earliest: ZonedDateTime? = null

        for (schedule in schedules) {
            if (!schedule.hasBlockingEffect) {
                continue
            }
            val candidate = nextStartInstant(schedule, now) ?: continue
            if (earliest == null || candidate.toInstant().isBefore(earliest.toInstant())) {
                earliest = candidate
            }
        }
        return earliest
    }

    /**
     * Returns the earliest future start, end, break expiry, or Quick Lock expiration instant across
     * [schedules], [quickLock], and [breakStates] strictly after [now]. Used to wake alarms for
     * enforcement start and end transitions (Device Owner suspension / DND / active guard cleanup).
     */
    fun nextTransitionInstant(
        schedules: List<BlockSchedule>,
        quickLock: QuickLockSession?,
        now: ZonedDateTime,
        breakStates: Map<String, ScheduleBreakState> = emptyMap(),
    ): ZonedDateTime? {
        var earliest: ZonedDateTime? = null
        fun consider(candidate: ZonedDateTime?) {
            if (candidate == null || !candidate.isAfter(now)) return
            if (earliest == null || candidate.toInstant().isBefore(earliest!!.toInstant())) {
                earliest = candidate
            }
        }

        val baseDate = now.toLocalDate()
        val nowMs = now.toInstant().toEpochMilli()
        for (schedule in schedules) {
            if (!schedule.enabled || schedule.daysOfWeek.isEmpty() || !schedule.hasBlockingEffect) {
                continue
            }
            consider(nextStartInstant(schedule, now))

            val endTime = LocalTime.of(schedule.endMinuteOfDay / 60, schedule.endMinuteOfDay % 60)
            val spillsNextDay = schedule.isOvernight || (schedule.isAllDay && schedule.startMinuteOfDay > 0)
            for (offset in -1L..7L) {
                val startDate = baseDate.plusDays(offset)
                if (startDate.dayOfWeek !in schedule.daysOfWeek) continue
                val endDate = if (spillsNextDay) startDate.plusDays(1) else startDate
                val endCandidate = ZonedDateTime.of(endDate, endTime, now.zone)
                if (endCandidate.isAfter(now)) {
                    consider(endCandidate)
                    break
                }
            }

            val breakUntilMs = breakStates[schedule.id]?.activeBreakUntilEpochMs ?: 0L
            if (breakUntilMs > nowMs) {
                consider(
                    ZonedDateTime.ofInstant(
                        java.time.Instant.ofEpochMilli(breakUntilMs),
                        now.zone,
                    ),
                )
            }
        }

        if (quickLock != null && quickLock.isActive(nowMs)) {
            val qlEnd = ZonedDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(quickLock.endsAtEpochMs),
                now.zone,
            )
            consider(qlEnd)
        }
        return earliest
    }
}
