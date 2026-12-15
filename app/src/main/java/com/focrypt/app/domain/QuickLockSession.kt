package com.focrypt.app.domain

data class QuickLockSession(
    val blockedPackages: Set<String> = emptySet(),
    val endsAtEpochMs: Long = 0L,
) {
    fun isActive(nowEpochMs: Long): Boolean {
        return blockedPackages.isNotEmpty() && endsAtEpochMs > nowEpochMs
    }

    fun remainingMs(nowEpochMs: Long): Long {
        return (endsAtEpochMs - nowEpochMs).coerceAtLeast(0L)
    }

    companion object {
        const val MIN_DURATION_MINUTES = 1
        const val MAX_DURATION_MINUTES = 1440
    }
}
