package com.focrypt.app.domain

data class PackageUsageToday(
    val foregroundMs: Long = 0L,
    val launchCount: Int = 0,
)

data class UsageRuleStatus(
    val rule: UsageLimitRule,
    val usedForegroundMs: Long,
    val usedOpens: Int,
    val isTimeLimitReached: Boolean,
    val isOpenLimitReached: Boolean,
) {
    val isLimitReached: Boolean
        get() = isTimeLimitReached || isOpenLimitReached

    val remainingTimeMs: Long?
        get() {
            if (rule.dailyTimeLimitMinutes <= 0 || isLimitReached) return null
            val limitMs = rule.dailyTimeLimitMinutes * 60_000L
            return (limitMs - usedForegroundMs).coerceAtLeast(0L)
        }
}

class UsageLimitEvaluator {

    fun evaluateRule(
        rule: UsageLimitRule,
        usageByPackage: Map<String, PackageUsageToday>,
    ): UsageRuleStatus {
        var totalMs = 0L
        var totalOpens = 0
        for (pkg in rule.targetPackages) {
            val usage = usageByPackage[pkg] ?: continue
            totalMs += usage.foregroundMs.coerceAtLeast(0L)
            totalOpens += usage.launchCount.coerceAtLeast(0)
        }
        val activeAndConfigured = rule.enabled && rule.hasLimitConfigured
        val timeReached = activeAndConfigured &&
            rule.dailyTimeLimitMinutes > 0 &&
            totalMs >= rule.dailyTimeLimitMinutes * 60_000L
        val openReached = activeAndConfigured &&
            rule.dailyOpenLimit > 0 &&
            totalOpens >= rule.dailyOpenLimit
        return UsageRuleStatus(
            rule = rule,
            usedForegroundMs = totalMs,
            usedOpens = totalOpens,
            isTimeLimitReached = timeReached,
            isOpenLimitReached = openReached,
        )
    }

    fun exceededRulesForPackage(
        rules: List<UsageLimitRule>,
        packageName: String,
        usageByPackage: Map<String, PackageUsageToday>,
    ): List<UsageLimitRule> {
        if (rules.isEmpty() || packageName.isBlank()) return emptyList()
        return rules.filter { rule ->
            rule.enabled &&
                rule.hasLimitConfigured &&
                packageName in rule.targetPackages &&
                evaluateRule(rule, usageByPackage).isLimitReached
        }
    }

    fun remainingMsForActivePackage(
        rules: List<UsageLimitRule>,
        packageName: String,
        usageByPackage: Map<String, PackageUsageToday>,
    ): Long? {
        if (rules.isEmpty() || packageName.isBlank()) return null
        var earliestMs: Long? = null
        for (rule in rules) {
            if (!rule.enabled || !rule.hasLimitConfigured || packageName !in rule.targetPackages) {
                continue
            }
            val status = evaluateRule(rule, usageByPackage)
            val rem = status.remainingTimeMs ?: continue
            if (rem > 0L && (earliestMs == null || rem < earliestMs)) {
                earliestMs = rem
            }
        }
        return earliestMs
    }
}
