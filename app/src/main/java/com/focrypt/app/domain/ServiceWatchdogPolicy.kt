package com.focrypt.app.domain

object ServiceWatchdogPolicy {

    const val MIN_NOTIFY_COOLDOWN_MS = 30 * 60_000L

    fun hasArmedProtection(config: BlockerConfig, nowEpochMs: Long): Boolean {
        if (config.tamperConfig.isLocked()) return true
        if (config.quickLock?.isActive(nowEpochMs) == true) return true
        return config.schedules.any { it.enabled && it.blockedPackages.isNotEmpty() }
    }

    fun shouldNotify(
        watchdogEnabled: Boolean,
        config: BlockerConfig,
        serviceEnabled: Boolean,
        serviceRunning: Boolean,
        lastNotifiedEpochMs: Long,
        nowEpochMs: Long,
    ): Boolean {
        if (!watchdogEnabled) return false
        if (serviceEnabled && serviceRunning) return false
        if (!hasArmedProtection(config, nowEpochMs)) return false
        if (lastNotifiedEpochMs > 0L && nowEpochMs - lastNotifiedEpochMs < MIN_NOTIFY_COOLDOWN_MS) {
            return false
        }
        return true
    }
}
