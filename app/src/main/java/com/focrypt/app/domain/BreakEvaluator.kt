package com.focrypt.app.domain

import java.time.ZonedDateTime

class BreakEvaluator(
    private val scheduleEvaluator: ScheduleEvaluator = ScheduleEvaluator(),
) {
    fun evaluateScheduleBreak(
        schedule: BlockSchedule,
        breakState: ScheduleBreakState?,
        now: ZonedDateTime,
    ): BreakStatus {
        if (!schedule.hasBreaksEnabled) {
            return BreakStatus.Disabled
        }

        val windowStart = scheduleEvaluator.currentWindowStart(schedule, now)
            ?: return BreakStatus.Disabled

        val nowMs = now.toInstant().toEpochMilli()
        val windowStartMs = windowStart.toInstant().toEpochMilli()

        if (breakState != null && nowMs < breakState.activeBreakUntilEpochMs) {
            return BreakStatus.OnBreak(
                breakUntilEpochMs = breakState.activeBreakUntilEpochMs,
                remainingMs = breakState.activeBreakUntilEpochMs - nowMs,
            )
        }

        val lastEndedMs = breakState?.lastBreakEndedAtEpochMs ?: 0L
        val anchorMs = if (lastEndedMs >= windowStartMs) lastEndedMs else windowStartMs
        val nextAvailableMs = anchorMs + schedule.breakIntervalMinutes * 60_000L

        return if (nowMs >= nextAvailableMs) {
            BreakStatus.Available(schedule.breakDurationMinutes)
        } else {
            BreakStatus.Cooldown(
                durationMinutes = schedule.breakDurationMinutes,
                availableAtEpochMs = nextAvailableMs,
                remainingMs = nextAvailableMs - nowMs,
            )
        }
    }

    fun evaluateCombinedBreak(
        blockingSchedules: List<BlockSchedule>,
        breakStates: Map<String, ScheduleBreakState>,
        now: ZonedDateTime,
    ): BreakStatus {
        if (blockingSchedules.isEmpty()) {
            return BreakStatus.Disabled
        }

        val statuses = blockingSchedules.map { schedule ->
            evaluateScheduleBreak(schedule, breakStates[schedule.id], now)
        }

        if (statuses.any { it is BreakStatus.Disabled || it is BreakStatus.OnBreak }) {
            return BreakStatus.Disabled
        }

        val minDuration = blockingSchedules.minOf { it.breakDurationMinutes }
        val cooldowns = statuses.filterIsInstance<BreakStatus.Cooldown>()
        if (cooldowns.isNotEmpty()) {
            val latest = cooldowns.maxBy { it.availableAtEpochMs }
            return BreakStatus.Cooldown(
                durationMinutes = minDuration,
                availableAtEpochMs = latest.availableAtEpochMs,
                remainingMs = latest.remainingMs,
            )
        }

        return BreakStatus.Available(durationMinutes = minDuration)
    }
}
