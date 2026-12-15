package com.focrypt.app.domain

object ScheduleTighteningChecker {

    fun canAddScheduleWithoutPasscode(config: BlockerConfig): Boolean {
        return !config.tamperConfig.isLocked() || config.tamperConfig.allowTightenWithoutPasscode
    }

    fun canToggleScheduleWithoutPasscode(config: BlockerConfig, targetEnabled: Boolean): Boolean {
        if (!config.tamperConfig.isLocked()) return true
        return config.tamperConfig.allowTightenWithoutPasscode && targetEnabled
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
        val packagesTighten = when (updated.blockMode) {
            BlockMode.BLOCKLIST -> updated.blockedPackages.containsAll(existing.blockedPackages)
            BlockMode.ALLOWLIST -> existing.blockedPackages.containsAll(updated.blockedPackages)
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
        // 00:00-00:00 All Day covers every minute of selected days.
        if (updated.isAllDay && updated.startMinuteOfDay == 0) {
            return true
        }
        // Same-day windows can expand earlier start and/or later end.
        val bothSameDay = !existing.isOvernight && !existing.isAllDay &&
            !updated.isOvernight && !updated.isAllDay
        if (bothSameDay) {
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
