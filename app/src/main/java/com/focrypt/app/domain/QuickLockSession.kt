package com.focrypt.app.domain

data class QuickLockSession(
    val blockedPackages: Set<String> = emptySet(),
    val blockedWebsites: Set<String> = emptySet(),
    val blockMode: BlockMode = BlockMode.BLOCKLIST,
    val allowEssentialApps: Boolean = true,
    val endsAtEpochMs: Long = 0L,
) {
    fun isActive(nowEpochMs: Long): Boolean {
        if (endsAtEpochMs <= nowEpochMs) return false
        return when (blockMode) {
            BlockMode.BLOCKLIST -> blockedPackages.isNotEmpty() || blockedWebsites.isNotEmpty()
            BlockMode.ALLOWLIST -> true
        }
    }

    fun remainingMs(nowEpochMs: Long): Long {
        return (endsAtEpochMs - nowEpochMs).coerceAtLeast(0L)
    }

    companion object {
        const val MIN_DURATION_MINUTES = 1
        const val MAX_DURATION_MINUTES = 1440
    }
}
