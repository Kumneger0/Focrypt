package com.focrypt.app.domain

data class UsageLimitRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val targetPackages: Set<String> = emptySet(),
    val dailyTimeLimitMinutes: Int = 0,
    val dailyOpenLimit: Int = 0,
) {
    init {
        require(id.isNotBlank()) { "UsageLimitRule id must not be blank" }
        require(dailyTimeLimitMinutes in 0..MAX_DAILY_TIME_MINUTES) {
            "dailyTimeLimitMinutes must be in 0..$MAX_DAILY_TIME_MINUTES, got $dailyTimeLimitMinutes"
        }
        require(dailyOpenLimit in 0..MAX_DAILY_OPENS) {
            "dailyOpenLimit must be in 0..$MAX_DAILY_OPENS, got $dailyOpenLimit"
        }
    }

    val hasLimitConfigured: Boolean
        get() = targetPackages.isNotEmpty() && (dailyTimeLimitMinutes > 0 || dailyOpenLimit > 0)

    fun formatRuleSummary(): String {
        val parts = ArrayList<String>(2)
        if (dailyTimeLimitMinutes > 0) {
            parts.add("${dailyTimeLimitMinutes}m/day")
        }
        if (dailyOpenLimit > 0) {
            val word = if (dailyOpenLimit == 1) "open" else "opens"
            parts.add("$dailyOpenLimit $word/day")
        }
        return if (parts.isEmpty()) "No limit" else parts.joinToString(" · ")
    }

    companion object {
        const val MAX_DAILY_TIME_MINUTES = 1440
        const val MAX_DAILY_OPENS = 500
    }
}
