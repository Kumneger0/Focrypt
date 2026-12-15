package com.focrypt.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class ServiceWatchdogPolicyTest {

    private val nowMs = 1_700_000_000_000L

    private fun armedSchedule(): BlockSchedule = BlockSchedule(
        id = "work",
        name = "Work",
        enabled = true,
        daysOfWeek = setOf(DayOfWeek.MONDAY),
        startMinuteOfDay = 9 * 60,
        endMinuteOfDay = 17 * 60,
        blockedPackages = setOf("com.example.ig"),
    )

    @Test
    fun notifiesOnlyWhenEnabledStoppedArmedAndOutsideCooldown() {
        val armed = BlockerConfig(schedules = listOf(armedSchedule()), watchdogAlertsEnabled = true)
        val unarmed = BlockerConfig(schedules = emptyList(), watchdogAlertsEnabled = true)

        // Disabled setting -> never notify
        assertFalse(
            ServiceWatchdogPolicy.shouldNotify(
                watchdogEnabled = false,
                config = armed,
                serviceEnabled = false,
                serviceRunning = false,
                lastNotifiedEpochMs = 0L,
                nowEpochMs = nowMs,
            ),
        )

        // Running normally -> never notify
        assertFalse(
            ServiceWatchdogPolicy.shouldNotify(
                watchdogEnabled = true,
                config = armed,
                serviceEnabled = true,
                serviceRunning = true,
                lastNotifiedEpochMs = 0L,
                nowEpochMs = nowMs,
            ),
        )

        // Nothing armed -> do not spam user
        assertFalse(
            ServiceWatchdogPolicy.shouldNotify(
                watchdogEnabled = true,
                config = unarmed,
                serviceEnabled = false,
                serviceRunning = false,
                lastNotifiedEpochMs = 0L,
                nowEpochMs = nowMs,
            ),
        )

        // Service disabled or killed while armed -> notify
        assertTrue(
            ServiceWatchdogPolicy.shouldNotify(
                watchdogEnabled = true,
                config = armed,
                serviceEnabled = false,
                serviceRunning = false,
                lastNotifiedEpochMs = 0L,
                nowEpochMs = nowMs,
            ),
        )
        assertTrue(
            ServiceWatchdogPolicy.shouldNotify(
                watchdogEnabled = true,
                config = armed,
                serviceEnabled = true,
                serviceRunning = false,
                lastNotifiedEpochMs = 0L,
                nowEpochMs = nowMs,
            ),
        )

        // Within 30m cooldown -> suppressed; after cooldown -> allowed
        assertFalse(
            ServiceWatchdogPolicy.shouldNotify(
                watchdogEnabled = true,
                config = armed,
                serviceEnabled = false,
                serviceRunning = false,
                lastNotifiedEpochMs = nowMs - 10 * 60_000L,
                nowEpochMs = nowMs,
            ),
        )
        assertTrue(
            ServiceWatchdogPolicy.shouldNotify(
                watchdogEnabled = true,
                config = armed,
                serviceEnabled = false,
                serviceRunning = false,
                lastNotifiedEpochMs = nowMs - ServiceWatchdogPolicy.MIN_NOTIFY_COOLDOWN_MS,
                nowEpochMs = nowMs,
            ),
        )
    }

    @Test
    fun tamperOrQuickLockCountsAsArmedProtection() {
        val tamperOnly = BlockerConfig(
            tamperConfig = TamperConfig(enabled = true, passcodeHash = "h", passcodeSalt = "s"),
        )
        assertTrue(ServiceWatchdogPolicy.hasArmedProtection(tamperOnly, nowMs))

        val quickLockOnly = BlockerConfig(
            quickLock = QuickLockSession(
                blockedPackages = setOf("com.example.yt"),
                endsAtEpochMs = nowMs + 60_000L,
            ),
        )
        assertTrue(ServiceWatchdogPolicy.hasArmedProtection(quickLockOnly, nowMs))
        assertFalse(ServiceWatchdogPolicy.hasArmedProtection(quickLockOnly, nowMs + 60_000L))
    }
}
