package com.focrypt.app.domain

data class BlockerConfig(
    val schedules: List<BlockSchedule> = emptyList(),
    val tamperConfig: TamperConfig = TamperConfig(),
    val breakStates: Map<String, ScheduleBreakState> = emptyMap(),
    val quickLock: QuickLockSession? = null,
    val watchdogAlertsEnabled: Boolean = false,
) {
    fun normalized(): BlockerConfig = copy(
        schedules = schedules.map { schedule ->
            schedule.copy(
                blockedPackages = schedule.blockedPackages
                    .filterTo(LinkedHashSet()) { it.isNotBlank() }
                    .toSet(),
            )
        },
        breakStates = breakStates.toMap(),
        quickLock = quickLock?.let { session ->
            val cleaned = session.blockedPackages
                .filterTo(LinkedHashSet()) { it.isNotBlank() }
                .toSet()
            if (cleaned.isEmpty() || session.endsAtEpochMs <= 0L) {
                null
            } else {
                session.copy(blockedPackages = cleaned)
            }
        },
    )
}
