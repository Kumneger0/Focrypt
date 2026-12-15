package com.focrypt.app.domain

data class TamperConfig(
    val enabled: Boolean = false,
    val passcodeHash: String = "",
    val passcodeSalt: String = "",
    val blockDeveloperOptions: Boolean = true,
    val blockDateAndTime: Boolean = true,
    val blockLanguageSettings: Boolean = true,
    val temporaryUnlockUntilEpochMs: Long = 0L,
) {
    fun isConfigured(): Boolean {
        return enabled && passcodeHash.isNotBlank() && passcodeSalt.isNotBlank()
    }

    fun isLocked(nowEpochMs: Long): Boolean {
        return isConfigured() && nowEpochMs >= temporaryUnlockUntilEpochMs
    }

    fun isTemporarilyUnlocked(nowEpochMs: Long): Boolean {
        return isConfigured() && nowEpochMs < temporaryUnlockUntilEpochMs
    }

    fun remainingUnlockMs(nowEpochMs: Long): Long {
        return if (isTemporarilyUnlocked(nowEpochMs)) {
            (temporaryUnlockUntilEpochMs - nowEpochMs).coerceAtLeast(0L)
        } else {
            0L
        }
    }
}
