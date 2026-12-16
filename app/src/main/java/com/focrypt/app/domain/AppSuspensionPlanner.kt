package com.focrypt.app.domain

import java.time.ZonedDateTime

object AppSuspensionPlanner {

    const val SETTINGS_PACKAGE = "com.android.settings"

    val CORE_NON_SUSPENDABLE_PACKAGES = setOf(
        "com.android.vending",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )

    fun needsLaunchablePackagesList(
        config: BlockerConfig,
        now: ZonedDateTime,
        scheduleEvaluator: ScheduleEvaluator = ScheduleEvaluator(),
        breakEvaluator: BreakEvaluator = BreakEvaluator(scheduleEvaluator),
    ): Boolean {
        val nowMs = now.toInstant().toEpochMilli()
        val quickLock = config.quickLock
        if (quickLock != null &&
            quickLock.isActive(nowMs) &&
            quickLock.blockMode == BlockMode.ALLOWLIST
        ) {
            return true
        }
        return scheduleEvaluator.activeSchedules(config.schedules, now).any { schedule ->
            schedule.blockMode == BlockMode.ALLOWLIST &&
                breakEvaluator.evaluateScheduleBreak(
                    schedule = schedule,
                    breakState = config.breakStates[schedule.id],
                    now = now,
                ) !is BreakStatus.OnBreak
        }
    }

    fun computePackagesToSuspend(
        config: BlockerConfig,
        now: ZonedDateTime,
        candidateLaunchablePackages: Set<String>,
        exemptPackages: Set<String>,
        selfPackageName: String,
        scheduleEvaluator: ScheduleEvaluator = ScheduleEvaluator(),
        breakEvaluator: BreakEvaluator = BreakEvaluator(scheduleEvaluator),
        usageLimitEvaluator: UsageLimitEvaluator = UsageLimitEvaluator(),
        usageByPackage: Map<String, PackageUsageToday> = emptyMap(),
        essentialPackages: Set<String> = emptySet(),
        nonSuspendablePackages: Set<String> = emptySet(),
    ): Set<String> {
        val result = LinkedHashSet<String>()
        val nowMs = now.toInstant().toEpochMilli()

        val quickLock = config.quickLock
        if (quickLock != null && quickLock.isActive(nowMs)) {
            when (quickLock.blockMode) {
                BlockMode.BLOCKLIST -> result.addAll(quickLock.blockedPackages)
                BlockMode.ALLOWLIST -> {
                    for (pkg in candidateLaunchablePackages) {
                        if (pkg !in quickLock.blockedPackages &&
                            !(quickLock.allowEssentialApps && pkg in essentialPackages)
                        ) {
                            result.add(pkg)
                        }
                    }
                }
            }
        }

        val activeSchedules = scheduleEvaluator.activeSchedules(config.schedules, now)
        for (schedule in activeSchedules) {
            val status = breakEvaluator.evaluateScheduleBreak(
                schedule = schedule,
                breakState = config.breakStates[schedule.id],
                now = now,
            )
            if (status is BreakStatus.OnBreak) {
                continue
            }
            when (schedule.blockMode) {
                BlockMode.BLOCKLIST -> result.addAll(schedule.blockedPackages)
                BlockMode.ALLOWLIST -> {
                    for (pkg in candidateLaunchablePackages) {
                        if (pkg !in schedule.blockedPackages &&
                            !(schedule.allowEssentialApps && pkg in essentialPackages)
                        ) {
                            result.add(pkg)
                        }
                    }
                }
            }
        }

        for (rule in config.usageLimits) {
            if (!rule.enabled || !rule.hasLimitConfigured) continue
            if (usageLimitEvaluator.evaluateRule(rule, usageByPackage).isLimitReached) {
                result.addAll(rule.targetPackages)
            }
        }

        result.removeAll { pkg ->
            pkg.isBlank() ||
                pkg == selfPackageName ||
                pkg == SETTINGS_PACKAGE ||
                pkg in exemptPackages ||
                pkg in CORE_NON_SUSPENDABLE_PACKAGES ||
                pkg in nonSuspendablePackages
        }
        return result
    }
}
