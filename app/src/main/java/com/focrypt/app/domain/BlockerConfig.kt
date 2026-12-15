package com.focrypt.app.domain

data class BlockerConfig(
    val schedules: List<BlockSchedule> = emptyList(),
    val tamperConfig: TamperConfig = TamperConfig(),
    val breakStates: Map<String, ScheduleBreakState> = emptyMap(),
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
    )
}
