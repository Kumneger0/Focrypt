package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PasscodeThrottleTest {

    @Test
    fun escalatesCooldownAfterFiveFailedAttemptsAndResetsOnSuccess() {
        val base = TamperConfig(
            enabled = true,
            passcodeHash = "hash",
            passcodeSalt = "salt",
        )
        val t0 = 1_700_000_000_000L

        var current = base
        assertEquals(5, PasscodeThrottle.attemptsBeforeLockout(current))

        // Failures 1..4 -> no lockout yet
        for (attempt in 1..4) {
            current = PasscodeThrottle.recordFailure(current, t0 + attempt * 1000L)
            assertEquals(attempt, current.failedPasscodeAttempts)
            assertEquals(0L, PasscodeThrottle.remainingLockoutMs(current, t0 + attempt * 1000L))
            assertEquals(5 - attempt, PasscodeThrottle.attemptsBeforeLockout(current))
        }

        // 5th failure -> 30s lockout
        current = PasscodeThrottle.recordFailure(current, t0 + 5_000L)
        assertEquals(5, current.failedPasscodeAttempts)
        assertEquals(0, PasscodeThrottle.attemptsBeforeLockout(current))
        assertEquals(30_000L, PasscodeThrottle.remainingLockoutMs(current, t0 + 5_000L))
        assertEquals(0L, PasscodeThrottle.remainingLockoutMs(current, t0 + 35_000L))

        // 6th failure -> 2m lockout
        current = PasscodeThrottle.recordFailure(current, t0 + 40_000L)
        assertEquals(120_000L, PasscodeThrottle.remainingLockoutMs(current, t0 + 40_000L))

        // 7th failure -> 5m lockout
        current = PasscodeThrottle.recordFailure(current, t0 + 200_000L)
        assertEquals(300_000L, PasscodeThrottle.remainingLockoutMs(current, t0 + 200_000L))

        // 8th & 9th failures -> capped at 15m lockout
        current = PasscodeThrottle.recordFailure(current, t0 + 600_000L)
        assertEquals(900_000L, PasscodeThrottle.remainingLockoutMs(current, t0 + 600_000L))
        current = PasscodeThrottle.recordFailure(current, t0 + 2_000_000L)
        assertEquals(900_000L, PasscodeThrottle.remainingLockoutMs(current, t0 + 2_000_000L))

        // Success clears counter and lockout
        val reset = PasscodeThrottle.recordSuccess(current)
        assertEquals(0, reset.failedPasscodeAttempts)
        assertEquals(0L, reset.passcodeLockoutUntilEpochMs)
        assertEquals(5, PasscodeThrottle.attemptsBeforeLockout(reset))
    }

    @Test
    fun formatCooldownRoundsUpSubSecondsAndMinutes() {
        assertEquals("0s", PasscodeThrottle.formatCooldown(0L))
        assertEquals("1s", PasscodeThrottle.formatCooldown(250L))
        assertEquals("30s", PasscodeThrottle.formatCooldown(30_000L))
        assertEquals("2m", PasscodeThrottle.formatCooldown(120_000L))
        assertEquals("2m 1s", PasscodeThrottle.formatCooldown(120_500L))
        assertEquals("15m", PasscodeThrottle.formatCooldown(900_000L))
    }
}
