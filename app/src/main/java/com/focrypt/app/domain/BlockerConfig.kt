package com.focrypt.app.domain

data class BlockerConfig(
    val schedules: List<BlockSchedule> = emptyList(),
    val tamperConfig: TamperConfig = TamperConfig(),
    val breakStates: Map<String, ScheduleBreakState> = emptyMap(),
    val quickLock: QuickLockSession? = null,
    val watchdogAlertsEnabled: Boolean = false,
    val preStartLockMinutes: Int = DEFAULT_PRE_START_LOCK_MINUTES,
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
            val emptyBlocklist = session.blockMode == BlockMode.BLOCKLIST && cleaned.isEmpty()
            if (emptyBlocklist || session.endsAtEpochMs <= 0L) {
                null
            } else {
                session.copy(blockedPackages = cleaned)
            }
        },
        preStartLockMinutes = preStartLockMinutes.coerceIn(0, MAX_PRE_START_LOCK_MINUTES),
    )

    companion object {
        const val DEFAULT_PRE_START_LOCK_MINUTES = 30
        const val MAX_PRE_START_LOCK_MINUTES = 240
    }
}
