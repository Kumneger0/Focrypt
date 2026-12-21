package com.focrypt.app.domain

data class BlockerConfig(
    val schedules: List<BlockSchedule> = emptyList(),
    val tamperConfig: TamperConfig = TamperConfig(),
    val breakStates: Map<String, ScheduleBreakState> = emptyMap(),
    val quickLock: QuickLockSession? = null,
    val watchdogAlertsEnabled: Boolean = false,
    val preStartLockMinutes: Int = DEFAULT_PRE_START_LOCK_MINUTES,
    val usageLimits: List<UsageLimitRule> = emptyList(),
    val hideBlockedNotifications: Boolean = false,
    val enableDndDuringLock: Boolean = false,
    val appGroups: List<AppGroup> = emptyList(),
) {
    fun normalized(): BlockerConfig = copy(
        schedules = schedules.map { schedule ->
            schedule.copy(
                blockedPackages = schedule.blockedPackages
                    .filterTo(LinkedHashSet()) { it.isNotBlank() }
                    .toSet(),
                blockedWebsites = schedule.blockedWebsites
                    .mapNotNullTo(LinkedHashSet()) { WebsiteMatcher.normalizeEntry(it) }
                    .toSet(),
            )
        },
        breakStates = breakStates.toMap(),
        quickLock = quickLock?.let { session ->
            val cleanedPackages = session.blockedPackages
                .filterTo(LinkedHashSet()) { it.isNotBlank() }
                .toSet()
            val cleanedWebsites = session.blockedWebsites
                .mapNotNullTo(LinkedHashSet()) { WebsiteMatcher.normalizeEntry(it) }
                .toSet()
            val emptyBlocklist = session.blockMode == BlockMode.BLOCKLIST &&
                cleanedPackages.isEmpty() &&
                cleanedWebsites.isEmpty()
            if (emptyBlocklist || session.endsAtEpochMs <= 0L) {
                null
            } else {
                session.copy(
                    blockedPackages = cleanedPackages,
                    blockedWebsites = cleanedWebsites,
                )
            }
        },
        preStartLockMinutes = preStartLockMinutes.coerceIn(0, MAX_PRE_START_LOCK_MINUTES),
        usageLimits = usageLimits.map { rule ->
            rule.copy(
                targetPackages = rule.targetPackages
                    .filterTo(LinkedHashSet()) { it.isNotBlank() }
                    .toSet(),
            )
        },
        appGroups = appGroups.mapNotNull { group ->
            val cleanName = group.name.trim()
            val cleanPackages = group.packages
                .filterTo(LinkedHashSet()) { it.isNotBlank() }
                .toSet()
            if (group.id.isBlank() || cleanName.isEmpty() || cleanPackages.isEmpty()) {
                null
            } else {
                group.copy(name = cleanName, packages = cleanPackages)
            }
        },
    )

    companion object {
        const val DEFAULT_PRE_START_LOCK_MINUTES = 30
        const val MAX_PRE_START_LOCK_MINUTES = 240
    }
}
