package com.focrypt.app.domain

import java.time.Duration
import java.time.ZonedDateTime

enum class WeakeningReason {
    DISABLED,
    REMOVED_BLOCKED_APPS,
    REMOVED_BLOCKED_WEBSITES,
    ADDED_ALLOWED_APPS,
    CHANGED_MODE,
    REMOVED_DAYS,
    SHORTENED_WINDOW,
    LOOSENED_BREAKS,
}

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

    fun evaluateLockState(
        schedule: BlockSchedule,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
        preStartLockMinutes: Int = BlockerConfig.DEFAULT_PRE_START_LOCK_MINUTES,
    ): ScheduleLockState {
        if (!schedule.enabled || schedule.daysOfWeek.isEmpty() || !schedule.hasBlockingEffect) {
            return ScheduleLockState.Unlocked
        }
        if (evaluator.isScheduleActive(schedule, now)) {
            return ScheduleLockState.Active
        }
        val windowMs = preStartLockMinutes.coerceAtLeast(0) * 60_000L
        if (windowMs <= 0L) {
            return ScheduleLockState.Unlocked
        }
        val nextStart = evaluator.nextStartInstant(schedule, now) ?: return ScheduleLockState.Unlocked
        val remainingMs = Duration.between(now, nextStart).toMillis()
        return if (remainingMs in 1L until windowMs) {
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
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        val lockState = evaluateLockState(schedule, now, evaluator, config.preStartLockMinutes)
        return if (lockState.isLocked) {
            ScheduleChangePolicy.BlockedByScheduleLock(lockState)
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
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        val lockState = evaluateLockState(existing, now, evaluator, config.preStartLockMinutes)
        return if (lockState.isLocked) {
            ScheduleChangePolicy.BlockedByScheduleLock(lockState)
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
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        val lockState = evaluateLockState(existing, now, evaluator, config.preStartLockMinutes)
        return if (lockState.isLocked) {
            ScheduleChangePolicy.BlockedByScheduleLock(lockState)
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    fun findBlockingLockForRestore(
        currentSchedules: List<BlockSchedule>,
        replacementSchedules: List<BlockSchedule>,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
        preStartLockMinutes: Int = BlockerConfig.DEFAULT_PRE_START_LOCK_MINUTES,
    ): Pair<BlockSchedule, ScheduleLockState>? {
        val replacementsById = replacementSchedules.associateBy { it.id }
        for (existing in currentSchedules) {
            val lockState = evaluateLockState(existing, now, evaluator, preStartLockMinutes)
            if (!lockState.isLocked) continue
            val replacement = replacementsById[existing.id]
            if (replacement == null || !isStrictTighteningEdit(existing, replacement)) {
                return existing to lockState
            }
        }
        return null
    }

    fun findBlockingUsageRuleLockForRestore(
        currentRules: List<UsageLimitRule>,
        replacementRules: List<UsageLimitRule>,
        usageByPackage: Map<String, PackageUsageToday>,
        evaluator: UsageLimitEvaluator = UsageLimitEvaluator(),
    ): UsageLimitRule? {
        val replacementsById = replacementRules.associateBy { it.id }
        for (existing in currentRules) {
            if (!existing.enabled || !existing.hasLimitConfigured) continue
            val reached = evaluator.evaluateRule(existing, usageByPackage).isLimitReached
            if (!reached) continue
            val replacement = replacementsById[existing.id]
            if (replacement == null || !isStrictTighteningUsageRule(existing, replacement)) {
                return existing
            }
        }
        return null
    }

    fun hasAnyBlockingSessionOrLock(
        config: BlockerConfig,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): Boolean {
        val nowEpochMs = now.toInstant().toEpochMilli()
        if (config.quickLock?.isActive(nowEpochMs) == true) {
            return true
        }
        return config.schedules.any { schedule ->
            evaluateLockState(schedule, now, evaluator, config.preStartLockMinutes).isLocked
        }
    }

    fun evaluatePreStartLockChangePolicy(
        config: BlockerConfig,
        targetMinutes: Int,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): ScheduleChangePolicy {
        if (targetMinutes >= config.preStartLockMinutes) {
            return ScheduleChangePolicy.Allowed
        }
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        val lockedStates = config.schedules.map { schedule ->
            evaluateLockState(schedule, now, evaluator, config.preStartLockMinutes)
        }.filter { it.isLocked }
        if (lockedStates.isNotEmpty()) {
            val preferred = lockedStates.firstOrNull { it is ScheduleLockState.Active }
                ?: lockedStates.first()
            return ScheduleChangePolicy.BlockedByScheduleLock(preferred)
        }
        return ScheduleChangePolicy.Allowed
    }

    fun evaluateActiveTamperGuardChangePolicy(
        config: BlockerConfig,
        targetEnabled: Boolean,
        now: ZonedDateTime,
        evaluator: ScheduleEvaluator = ScheduleEvaluator(),
    ): ScheduleChangePolicy {
        if (targetEnabled) {
            return ScheduleChangePolicy.Allowed
        }
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        return if (hasAnyBlockingSessionOrLock(config, now, evaluator)) {
            ScheduleChangePolicy.BlockedByScheduleLock(ScheduleLockState.Active)
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    fun evaluateStopQuickLockPolicy(config: BlockerConfig): ScheduleChangePolicy {
        return if (config.tamperConfig.isLocked()) {
            ScheduleChangePolicy.RequiresPasscode
        } else {
            ScheduleChangePolicy.BlockedByScheduleLock(ScheduleLockState.Active)
        }
    }

    fun isStrictTighteningQuickLock(
        existing: QuickLockSession,
        updatedPackages: Set<String>,
        updatedMode: BlockMode,
        updatedEndsAtEpochMs: Long,
        updatedWebsites: Set<String> = existing.blockedWebsites,
        updatedAllowEssentialApps: Boolean = existing.allowEssentialApps,
    ): Boolean {
        if (updatedEndsAtEpochMs < existing.endsAtEpochMs) {
            return false
        }
        if (!updatedWebsites.containsAll(existing.blockedWebsites)) {
            return false
        }
        if (existing.blockMode == BlockMode.ALLOWLIST &&
            updatedMode == BlockMode.ALLOWLIST &&
            !existing.allowEssentialApps &&
            updatedAllowEssentialApps
        ) {
            return false
        }
        return doPackagesTighten(existing.blockMode, existing.blockedPackages, updatedMode, updatedPackages)
    }

    fun isStrictTighteningUsageRule(
        existing: UsageLimitRule,
        updated: UsageLimitRule,
    ): Boolean {
        if (existing.enabled && !updated.enabled) {
            return false
        }
        if (!updated.targetPackages.containsAll(existing.targetPackages)) {
            return false
        }
        if (existing.dailyTimeLimitMinutes > 0) {
            if (updated.dailyTimeLimitMinutes !in 1..existing.dailyTimeLimitMinutes) {
                return false
            }
        }
        if (existing.dailyOpenLimit > 0) {
            if (updated.dailyOpenLimit !in 1..existing.dailyOpenLimit) {
                return false
            }
        }
        return true
    }

    fun evaluateUsageRuleTogglePolicy(
        config: BlockerConfig,
        rule: UsageLimitRule,
        targetEnabled: Boolean,
        isLimitReachedToday: Boolean,
    ): ScheduleChangePolicy {
        if (targetEnabled || !rule.enabled) {
            return ScheduleChangePolicy.Allowed
        }
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        return if (isLimitReachedToday) {
            ScheduleChangePolicy.BlockedByScheduleLock(ScheduleLockState.Active)
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    fun evaluateUsageRuleEditPolicy(
        config: BlockerConfig,
        existing: UsageLimitRule,
        updated: UsageLimitRule,
        isLimitReachedToday: Boolean,
    ): ScheduleChangePolicy {
        if (isStrictTighteningUsageRule(existing, updated)) {
            return ScheduleChangePolicy.Allowed
        }
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        return if (isLimitReachedToday) {
            ScheduleChangePolicy.BlockedByScheduleLock(ScheduleLockState.Active)
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    fun evaluateUsageRuleDeletePolicy(
        config: BlockerConfig,
        isLimitReachedToday: Boolean,
    ): ScheduleChangePolicy {
        if (config.tamperConfig.isLocked()) {
            return ScheduleChangePolicy.RequiresPasscode
        }
        return if (isLimitReachedToday) {
            ScheduleChangePolicy.BlockedByScheduleLock(ScheduleLockState.Active)
        } else {
            ScheduleChangePolicy.Allowed
        }
    }

    /**
     * Returns all reasons why [updated] weakens [existing], or an empty list if [updated]
     * is at least as strict as [existing] in every dimension.
     */
    fun findWeakeningReasons(existing: BlockSchedule, updated: BlockSchedule): List<WeakeningReason> {
        val reasons = ArrayList<WeakeningReason>(4)
        if (existing.enabled && !updated.enabled) {
            reasons.add(WeakeningReason.DISABLED)
        }
        when (existing.blockMode to updated.blockMode) {
            BlockMode.BLOCKLIST to BlockMode.BLOCKLIST -> {
                if (!updated.blockedPackages.containsAll(existing.blockedPackages)) {
                    reasons.add(WeakeningReason.REMOVED_BLOCKED_APPS)
                }
            }
            BlockMode.ALLOWLIST to BlockMode.ALLOWLIST -> {
                if (!existing.blockedPackages.containsAll(updated.blockedPackages) ||
                    (!existing.allowEssentialApps && updated.allowEssentialApps)
                ) {
                    reasons.add(WeakeningReason.ADDED_ALLOWED_APPS)
                }
            }
            BlockMode.BLOCKLIST to BlockMode.ALLOWLIST -> {
                if (!existing.blockedPackages.none { it in updated.blockedPackages }) {
                    reasons.add(WeakeningReason.ADDED_ALLOWED_APPS)
                }
            }
            BlockMode.ALLOWLIST to BlockMode.BLOCKLIST -> {
                reasons.add(WeakeningReason.CHANGED_MODE)
            }
        }
        if (!updated.blockedWebsites.containsAll(existing.blockedWebsites)) {
            reasons.add(WeakeningReason.REMOVED_BLOCKED_WEBSITES)
        }
        if (!updated.daysOfWeek.containsAll(existing.daysOfWeek)) {
            reasons.add(WeakeningReason.REMOVED_DAYS)
        }
        if (!isTimeWindowAtLeastAsStrict(existing, updated)) {
            reasons.add(WeakeningReason.SHORTENED_WINDOW)
        }
        if (!areBreaksAtLeastAsStrict(existing, updated)) {
            reasons.add(WeakeningReason.LOOSENED_BREAKS)
        }
        return reasons
    }

    /**
     * Returns true if [updated] is at least as strict as [existing] in every dimension
     * (enabled state, blocked/allowed apps, active days, covered time window, and break rules).
     *
     * In BLOCKLIST mode, tightening means blocking MORE apps (superset).
     * In ALLOWLIST mode, tightening means allowing FEWER apps (subset).
     */
    fun isStrictTighteningEdit(existing: BlockSchedule, updated: BlockSchedule): Boolean {
        return findWeakeningReasons(existing, updated).isEmpty()
    }

    private fun doPackagesTighten(
        existingMode: BlockMode,
        existingPackages: Set<String>,
        updatedMode: BlockMode,
        updatedPackages: Set<String>,
    ): Boolean {
        return when (existingMode to updatedMode) {
            BlockMode.BLOCKLIST to BlockMode.BLOCKLIST ->
                updatedPackages.containsAll(existingPackages)
            BlockMode.ALLOWLIST to BlockMode.ALLOWLIST ->
                existingPackages.containsAll(updatedPackages)
            BlockMode.BLOCKLIST to BlockMode.ALLOWLIST ->
                existingPackages.none { it in updatedPackages }
            BlockMode.ALLOWLIST to BlockMode.BLOCKLIST -> false
            else -> false
        }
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
