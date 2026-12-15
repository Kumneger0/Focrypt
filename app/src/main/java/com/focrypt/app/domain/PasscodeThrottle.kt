package com.focrypt.app.domain

import kotlin.math.ceil

object PasscodeThrottle {
    const val FREE_ATTEMPTS = 5

    private val COOLDOWN_DURATIONS_MS = longArrayOf(
        30_000L,   // 5th failure -> 30s
        120_000L,  // 6th failure -> 2m
        300_000L,  // 7th failure -> 5m
        900_000L,  // 8th+ failure -> 15m
    )

    fun remainingLockoutMs(tamper: TamperConfig, nowEpochMs: Long): Long {
        if (!tamper.isConfigured()) return 0L
        return (tamper.passcodeLockoutUntilEpochMs - nowEpochMs).coerceAtLeast(0L)
    }

    fun attemptsBeforeLockout(tamper: TamperConfig): Int {
        return (FREE_ATTEMPTS - tamper.failedPasscodeAttempts.coerceAtLeast(0)).coerceAtLeast(0)
    }

    fun cooldownMsForAttempts(failedAttempts: Int): Long {
        if (failedAttempts < FREE_ATTEMPTS) return 0L
        val index = (failedAttempts - FREE_ATTEMPTS).coerceAtMost(COOLDOWN_DURATIONS_MS.lastIndex)
        return COOLDOWN_DURATIONS_MS[index]
    }

    fun recordFailure(tamper: TamperConfig, nowEpochMs: Long): TamperConfig {
        val nextAttempts = tamper.failedPasscodeAttempts.coerceAtLeast(0) + 1
        val cooldownMs = cooldownMsForAttempts(nextAttempts)
        val lockoutUntil = if (cooldownMs > 0L) nowEpochMs + cooldownMs else 0L
        return tamper.copy(
            failedPasscodeAttempts = nextAttempts,
            passcodeLockoutUntilEpochMs = lockoutUntil,
        )
    }

    fun recordSuccess(tamper: TamperConfig): TamperConfig {
        return tamper.copy(
            failedPasscodeAttempts = 0,
            passcodeLockoutUntilEpochMs = 0L,
        )
    }

    fun formatCooldown(remainingMs: Long): String {
        if (remainingMs <= 0L) return "0s"
        val totalSeconds = ceil(remainingMs / 1000.0).toLong().coerceAtLeast(1L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return when {
            minutes == 0L -> "${seconds}s"
            seconds == 0L -> "${minutes}m"
            else -> "${minutes}m ${seconds}s"
        }
    }
}
