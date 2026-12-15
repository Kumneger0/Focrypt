package com.focrypt.app.domain

import java.time.Duration
import java.time.ZonedDateTime

sealed class ScheduleLockState {
    data object Unlocked : ScheduleLockState()
    data object Active : ScheduleLockState()
    data class StartingSoon(val remainingMs: Long) : ScheduleLockState()

    val isLocked: Boolean
        get() = this !is Unlocked
}

sealed class ScheduleChangePolicy {
    data object Allowed : ScheduleChangePolicy()
    data object RequiresPasscode : ScheduleChangePolicy()
    data class BlockedByScheduleLock(val lockState: ScheduleLockState) : ScheduleChangePolicy()
}

object ScheduleTighteningChecker {

    const val PRE_START_LOCK_WINDOW_MS = 30L * 60_000L

    fun evaluateLockState(
        schedule: BlockSchedule,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): ScheduleLockState {
        if (!schedule.enabled || schedule.daysOfWeek.isEmpty()) {
            return ScheduleLockState.Unlocked
        }
        if (evaluator.isScheduleActive(schedule, now)) {
            return ScheduleLockState.Active
        }
        val nextStart = evaluator.nextStartInstant(schedule, now) ?: return ScheduleLockState.Unlocked
        val remainingMs = Duration.between(now, nextStart).toMillis()
        return if (remainingMs in 1L until PRE_START_LOCK_WINDOW_MS) {
            ScheduleLockState.StartingSoon(remainingMs)
        } else {
            ScheduleLockState.Unlocked
        }
    }

    fun evaluateTogglePolicy(
        config: BlockerConfig,
        schedule: BlockSchedule,
        targetEnabled: Boolean,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): ScheduleChangePolicy {
        if (targetEnabled || !schedule.enabled) {
            return ScheduleChangePolicy.Allowed
        }
        val lockState = evaluateLockState(schedule, now, evaluator)
        if (lockState.isLocked) {
            return ScheduleChangePolicy.BlockedByScheduleLock(lockState)
        }
        return if (config.tamperConfig.isLocked()) {
            ScheduleChangePolicy.RequiresPasscode
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    fun evaluateEditPolicy(
        config: BlockerConfig,
        existing: BlockSchedule,
        updated: BlockSchedule,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): ScheduleChangePolicy {
        if (isStrictTighteningEdit(existing, updated)) {
            return ScheduleChangePolicy.Allowed
        }
        val lockState = evaluateLockState(existing, now, evaluator)
        if (lockState.isLocked) {
            return ScheduleChangePolicy.BlockedByScheduleLock(lockState)
        }
        return if (config.tamperConfig.isLocked()) {
            ScheduleChangePolicy.RequiresPasscode
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    fun evaluateDeletePolicy(
        config: BlockerConfig,
        existing: BlockSchedule,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): ScheduleChangePolicy {
        val lockState = evaluateLockState(existing, now, evaluator)
        if (lockState.isLocked) {
            return ScheduleChangePolicy.BlockedByScheduleLock(lockState)
        }
        return if (config.tamperConfig.isLocked()) {
            ScheduleChangePolicy.RequiresPasscode
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    fun findBlockingLockForRestore(
        currentSchedules: List<BlockSchedule>,
        replacementSchedules: List<BlockSchedule>,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): Pair<BlockSchedule, ScheduleLockState>? {
        val replacementsById = replacementSchedules.associateBy { it.id }
        for (existing in currentSchedules) {
            val lockState = evaluateLockState(existing, now, evaluator)
            if (!lockState.isLocked) continue
            val replacement = replacementsById[existing.id]
            if (replacement == null || !isStrictTighteningEdit(existing, replacement)) {
                return existing to lockState
            }
        }
        return null
    }

    /**
     * Returns true if [updated] is at least as strict as [existing] in every dimension
     * (enabled state, blocked/allowed apps, active days, covered time window, and break rules).
     *
     * In BLOCKLIST mode, tightening means blocking MORE apps (superset).
     * In ALLOWLIST mode, tightening means allowing FEWER apps (subset).
     */
    fun isStrictTighteningEdit(existing: BlockSchedule, updated: BlockSchedule): Boolean {
        if (existing.enabled && !updated.enabled) {
            return false
        }
        val packagesTighten = when (existing.blockMode to updated.blockMode) {
            BlockMode.BLOCKLIST to BlockMode.BLOCKLIST ->
                updated.blockedPackages.containsAll(existing.blockedPackages)
            BlockMode.ALLOWLIST to BlockMode.ALLOWLIST ->
                existing.blockedPackages.containsAll(updated.blockedPackages)
            BlockMode.BLOCKLIST to BlockMode.ALLOWLIST ->
                existing.blockedPackages.none { it in updated.blockedPackages }
            BlockMode.ALLOWLIST to BlockMode.BLOCKLIST -> false
            else -> false
        }
        if (!packagesTighten) {
            return false
        }
        if (!updated.daysOfWeek.containsAll(existing.daysOfWeek)) {
            return false
        }
        if (!isTimeWindowAtLeastAsStrict(existing, updated)) {
            return false
        }
        return areBreaksAtLeastAsStrict(existing, updated)
    }

    private fun isTimeWindowAtLeastAsStrict(existing: BlockSchedule, updated: BlockSchedule): Boolean {
        if (updated.startMinuteOfDay == existing.startMinuteOfDay &&
            updated.endMinuteOfDay == existing.endMinuteOfDay
        ) {
            return true
        }
        val existingSpillsNextDay = existing.isOvernight || (existing.isAllDay && existing.startMinuteOfDay > 0)
        // 00:00-00:00 All Day covers every minute of selected days.
        if (updated.isAllDay && updated.startMinuteOfDay == 0) {
            return if (!existingSpillsNextDay) {
                true
            } else {
                existing.daysOfWeek.all { it.plus(1) in updated.daysOfWeek }
            }
        }
        val existingSameDay = !existing.isOvernight && !existing.isAllDay
        val updatedSameDay = !updated.isOvernight && !updated.isAllDay
        if (existingSameDay && updatedSameDay) {
            return updated.startMinuteOfDay <= existing.startMinuteOfDay &&
                updated.endMinuteOfDay >= existing.endMinuteOfDay
        }
        if (existingSameDay && updated.isOvernight) {
            return updated.startMinuteOfDay <= existing.startMinuteOfDay
        }
        if (existing.isOvernight && updated.isOvernight) {
            return updated.startMinuteOfDay <= existing.startMinuteOfDay &&
                updated.endMinuteOfDay >= existing.endMinuteOfDay
        }
        return false
    }

    private fun areBreaksAtLeastAsStrict(existing: BlockSchedule, updated: BlockSchedule): Boolean {
        if (!existing.hasBreaksEnabled) {
            return !updated.hasBreaksEnabled
        }
        if (!updated.hasBreaksEnabled) {
            // Removing scheduled breaks makes the schedule stricter.
            return true
        }
        return updated.breakDurationMinutes <= existing.breakDurationMinutes &&
            updated.breakIntervalMinutes >= existing.breakIntervalMinutes
    }
}
