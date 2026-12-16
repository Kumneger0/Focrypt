package com.focrypt.app.domain

/**
 * In-memory, foreground-scoped passcode unlock state.
 * Unlocks after a verified passcode entry inside Focrypt and automatically locks
 * as soon as no Focrypt activity remains started (exit, home, app switch, screen off).
 */
class PasscodeSessionManager {

    private var unlockedForPasscodeHash: String? = null
    private var startedActivityCount: Int = 0
    private var isChangingConfigurations: Boolean = false

    @Synchronized
    fun isUnlocked(tamperConfig: TamperConfig): Boolean {
        return tamperConfig.isLocked() &&
            tamperConfig.passcodeHash.isNotEmpty() &&
            unlockedForPasscodeHash == tamperConfig.passcodeHash
    }

    @Synchronized
    fun markUnlocked(tamperConfig: TamperConfig) {
        if (tamperConfig.isLocked() && tamperConfig.passcodeHash.isNotEmpty()) {
            unlockedForPasscodeHash = tamperConfig.passcodeHash
        }
    }

    @Synchronized
    fun lock() {
        unlockedForPasscodeHash = null
    }

    @Synchronized
    fun onActivityStarted(isExcludedActivity: Boolean = false) {
        if (isExcludedActivity) {
            lock()
            return
        }
        startedActivityCount++
        isChangingConfigurations = false
    }

    @Synchronized
    fun onActivityStopped(
        isChangingConfigurations: Boolean,
        isExcludedActivity: Boolean = false,
    ) {
        if (isExcludedActivity) return
        this.isChangingConfigurations = isChangingConfigurations
        startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
        if (startedActivityCount == 0 && !isChangingConfigurations) {
            lock()
        }
    }
}
