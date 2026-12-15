package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageLimitEvaluatorTest {

    private val evaluator = UsageLimitEvaluator()

    @Test
    fun evaluatesTimeAndOpenLimitsAcrossMultipleApps() {
        val rule = UsageLimitRule(
            id = "social",
            name = "Social Cap",
            enabled = true,
            targetPackages = setOf("com.ig", "com.tt"),
            dailyTimeLimitMinutes = 30,
            dailyOpenLimit = 5,
        )

        val underUsage = mapOf(
            "com.ig" to PackageUsageToday(foregroundMs = 15 * 60_000L, launchCount = 2),
            "com.tt" to PackageUsageToday(foregroundMs = 10 * 60_000L, launchCount = 2),
        )
        val underStatus = evaluator.evaluateRule(rule, underUsage)
        assertFalse(underStatus.isLimitReached)
        assertEquals(5 * 60_000L, underStatus.remainingTimeMs)
        assertTrue(evaluator.exceededRulesForPackage(listOf(rule), "com.ig", underUsage).isEmpty())
        assertEquals(5 * 60_000L, evaluator.remainingMsForActivePackage(listOf(rule), "com.ig", underUsage))

        val timeExceededUsage = mapOf(
            "com.ig" to PackageUsageToday(foregroundMs = 20 * 60_000L, launchCount = 1),
            "com.tt" to PackageUsageToday(foregroundMs = 10 * 60_000L, launchCount = 1),
        )
        val timeStatus = evaluator.evaluateRule(rule, timeExceededUsage)
        assertTrue(timeStatus.isTimeLimitReached)
        assertFalse(timeStatus.isOpenLimitReached)
        assertTrue(timeStatus.isLimitReached)
        assertNull(timeStatus.remainingTimeMs)
        assertEquals(listOf("social"), evaluator.exceededRulesForPackage(listOf(rule), "com.tt", timeExceededUsage).map { it.id })

        val opensExceededUsage = mapOf(
            "com.ig" to PackageUsageToday(foregroundMs = 5 * 60_000L, launchCount = 3),
            "com.tt" to PackageUsageToday(foregroundMs = 2 * 60_000L, launchCount = 2),
        )
        val opensStatus = evaluator.evaluateRule(rule, opensExceededUsage)
        assertFalse(opensStatus.isTimeLimitReached)
        assertTrue(opensStatus.isOpenLimitReached)
        assertTrue(opensStatus.isLimitReached)

        // Disabled rule is never exceeded
        val disabled = rule.copy(enabled = false)
        assertTrue(evaluator.exceededRulesForPackage(listOf(disabled), "com.ig", timeExceededUsage).isEmpty())
        assertNull(evaluator.remainingMsForActivePackage(listOf(disabled), "com.ig", underUsage))
    }
}
