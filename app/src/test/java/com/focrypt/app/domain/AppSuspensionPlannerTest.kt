package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class AppSuspensionPlannerTest {

    private val selfPkg = "com.focrypt.app"
    private val tuesdayTenAm = ZonedDateTime.of(2026, 12, 15, 10, 0, 0, 0, ZoneId.of("UTC"))

    @Test
    fun computesBlocklistAllowlistBreaksQuickLockUsageLimitsAndSafetyExclusions() {
        val nowMs = tuesdayTenAm.toInstant().toEpochMilli()
        val activeSchedule = BlockSchedule(
            id = "s1",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf(
                "com.example.ig",
                selfPkg,
                AppSuspensionPlanner.SETTINGS_PACKAGE,
                "com.android.dialer",
            ),
            breakDurationMinutes = 10,
            breakIntervalMinutes = 60,
        )
        val allowlistSchedule = BlockSchedule(
            id = "s2",
            name = "Allowlist",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("com.example.slack"),
            blockMode = BlockMode.ALLOWLIST,
        )
        val usageRule = UsageLimitRule(
            id = "u1",
            name = "YT",
            enabled = true,
            targetPackages = setOf("com.example.yt"),
            dailyTimeLimitMinutes = 20,
        )

        val candidates = setOf("com.example.slack", "com.example.ig", "com.example.games", "com.android.dialer")
        val exempt = setOf("com.android.dialer", "com.android.systemui")
        val usage = mapOf("com.example.yt" to PackageUsageToday(foregroundMs = 25 * 60_000L, launchCount = 1))

        // Active blocklist + exceeded usage limit; safety packages excluded
        val blocklistConfig = BlockerConfig(
            schedules = listOf(activeSchedule),
            usageLimits = listOf(usageRule),
        )
        assertFalse(AppSuspensionPlanner.needsLaunchablePackagesList(blocklistConfig, tuesdayTenAm))
        assertEquals(
            setOf("com.example.ig", "com.example.yt"),
            AppSuspensionPlanner.computePackagesToSuspend(
                config = blocklistConfig,
                now = tuesdayTenAm,
                candidateLaunchablePackages = candidates,
                exemptPackages = exempt,
                selfPackageName = selfPkg,
                usageByPackage = usage,
            ),
        )

        // Schedule on break is skipped, while Quick Lock still suspends
        val onBreakWithQuickLock = BlockerConfig(
            schedules = listOf(activeSchedule),
            breakStates = mapOf(
                activeSchedule.id to ScheduleBreakState(
                    activeBreakUntilEpochMs = nowMs + 5 * 60_000L,
                    lastBreakEndedAtEpochMs = nowMs + 5 * 60_000L,
                ),
            ),
            quickLock = QuickLockSession(
                blockedPackages = setOf("com.example.reddit"),
                endsAtEpochMs = nowMs + 30 * 60_000L,
            ),
        )
        assertEquals(
            setOf("com.example.reddit"),
            AppSuspensionPlanner.computePackagesToSuspend(
                config = onBreakWithQuickLock,
                now = tuesdayTenAm,
                candidateLaunchablePackages = candidates,
                exemptPackages = exempt,
                selfPackageName = selfPkg,
            ),
        )

        // Allowlist schedule needs launchable list and suspends non-allowed candidates
        val allowlistConfig = BlockerConfig(schedules = listOf(allowlistSchedule))
        assertTrue(AppSuspensionPlanner.needsLaunchablePackagesList(allowlistConfig, tuesdayTenAm))
        assertEquals(
            setOf("com.example.ig", "com.example.games"),
            AppSuspensionPlanner.computePackagesToSuspend(
                config = allowlistConfig,
                now = tuesdayTenAm,
                candidateLaunchablePackages = candidates,
                exemptPackages = exempt,
                selfPackageName = selfPkg,
            ),
        )

        // Essential apps are preserved in Allowlist when allowEssentialApps = true,
        // and suspended (except system-exempt/Settings) when allowEssentialApps = false
        val essential = setOf(
            "com.google.android.apps.messaging",
            "com.google.android.deskclock",
            "com.android.settings",
        )
        val candidatesWithEssential = candidates + essential
        assertEquals(
            setOf("com.example.ig", "com.example.games"),
            AppSuspensionPlanner.computePackagesToSuspend(
                config = allowlistConfig,
                now = tuesdayTenAm,
                candidateLaunchablePackages = candidatesWithEssential,
                exemptPackages = exempt,
                selfPackageName = selfPkg,
                essentialPackages = essential,
            ),
        )

        val strictAllowlistConfig = BlockerConfig(
            schedules = listOf(allowlistSchedule.copy(allowEssentialApps = false)),
        )
        assertEquals(
            setOf(
                "com.example.ig",
                "com.example.games",
                "com.google.android.apps.messaging",
                "com.google.android.deskclock",
            ),
            AppSuspensionPlanner.computePackagesToSuspend(
                config = strictAllowlistConfig,
                now = tuesdayTenAm,
                candidateLaunchablePackages = candidatesWithEssential,
                exemptPackages = exempt,
                selfPackageName = selfPkg,
                essentialPackages = essential,
            ),
        )
    }

    @Test
    fun excludesCoreAndDynamicNonSuspendablePackagesInBlocklistAndAllowlist() {
        val nonSuspendableCandidates = setOf(
            "com.android.vending",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.oem.custominstaller",
            "com.example.youtube",
            "com.example.slack",
        )
        val blocklistSchedule = BlockSchedule(
            id = "b1",
            name = "Block all",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = nonSuspendableCandidates,
            blockMode = BlockMode.BLOCKLIST,
        )
        val strictAllowlistSchedule = BlockSchedule(
            id = "a1",
            name = "Allow slack",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("com.example.slack"),
            blockMode = BlockMode.ALLOWLIST,
            allowEssentialApps = false,
        )

        val customNonSuspendable = setOf("com.oem.custominstaller")

        assertEquals(
            setOf("com.example.youtube", "com.example.slack"),
            AppSuspensionPlanner.computePackagesToSuspend(
                config = BlockerConfig(schedules = listOf(blocklistSchedule)),
                now = tuesdayTenAm,
                candidateLaunchablePackages = nonSuspendableCandidates,
                exemptPackages = emptySet(),
                selfPackageName = selfPkg,
                nonSuspendablePackages = customNonSuspendable,
            ),
        )

        assertEquals(
            setOf("com.example.youtube"),
            AppSuspensionPlanner.computePackagesToSuspend(
                config = BlockerConfig(schedules = listOf(strictAllowlistSchedule)),
                now = tuesdayTenAm,
                candidateLaunchablePackages = nonSuspendableCandidates,
                exemptPackages = emptySet(),
                selfPackageName = selfPkg,
                nonSuspendablePackages = customNonSuspendable,
            ),
        )
    }
}
