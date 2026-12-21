package com.focrypt.app.data

import android.content.Context
import android.content.SharedPreferences
import com.focrypt.app.domain.AppGroup
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.PasscodeHasher
import com.focrypt.app.domain.PasscodeThrottle
import com.focrypt.app.domain.QuickLockSession
import com.focrypt.app.domain.ScheduleBreakState
import com.focrypt.app.domain.TamperConfig
import com.focrypt.app.domain.UsageLimitRule
import java.util.concurrent.CopyOnWriteArraySet

class ConfigRepository(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private val listeners = CopyOnWriteArraySet<(BlockerConfig) -> Unit>()

    @Volatile
    private var cachedConfig: BlockerConfig? = null

    fun getConfig(): BlockerConfig {
        cachedConfig?.let { return it }
        synchronized(lock) {
            cachedConfig?.let { return it }
            val loaded = ConfigSerializer.deserialize(prefs.getString(KEY_CONFIG_JSON, null))
            cachedConfig = loaded
            return loaded
        }
    }

    fun updateConfig(transform: (BlockerConfig) -> BlockerConfig): BlockerConfig {
        var changed = false
        val updated = synchronized(lock) {
            val current = cachedConfig ?: ConfigSerializer.deserialize(
                prefs.getString(KEY_CONFIG_JSON, null),
            )
            val next = transform(current).normalized()
            if (next == current) {
                cachedConfig = current
                current
            } else {
                changed = true
                cachedConfig = next
                prefs.edit().putString(KEY_CONFIG_JSON, ConfigSerializer.serialize(next)).apply()
                next
            }
        }
        if (changed) {
            for (listener in listeners) {
                listener(updated)
            }
        }
        return updated
    }

    fun upsertSchedule(schedule: BlockSchedule): BlockerConfig {
        return updateConfig { current ->
            val nextSchedules = current.schedules.toMutableList()
            val index = nextSchedules.indexOfFirst { it.id == schedule.id }
            if (index >= 0) {
                nextSchedules[index] = schedule
            } else {
                nextSchedules.add(schedule)
            }
            current.copy(schedules = nextSchedules)
        }
    }

    fun deleteSchedule(scheduleId: String): BlockerConfig {
        return updateConfig { current ->
            current.copy(
                schedules = current.schedules.filterNot { it.id == scheduleId },
                breakStates = current.breakStates - scheduleId,
            )
        }
    }

    fun replaceSchedules(schedules: List<BlockSchedule>): BlockerConfig {
        return updateConfig { current ->
            current.copy(
                schedules = schedules.toList(),
                breakStates = emptyMap(),
            )
        }
    }

    fun replaceSchedulesAndUsageLimits(
        schedules: List<BlockSchedule>,
        usageLimits: List<UsageLimitRule>,
        appGroups: List<AppGroup>? = null,
    ): BlockerConfig {
        return updateConfig { current ->
            current.copy(
                schedules = schedules.toList(),
                usageLimits = usageLimits.toList(),
                appGroups = appGroups?.toList() ?: current.appGroups,
                breakStates = emptyMap(),
            )
        }
    }

    fun upsertAppGroup(group: AppGroup): BlockerConfig {
        return updateConfig { current ->
            val next = current.appGroups.toMutableList()
            val index = next.indexOfFirst { it.id == group.id }
            if (index >= 0) {
                next[index] = group
            } else {
                next.add(group)
            }
            current.copy(appGroups = next)
        }
    }

    fun deleteAppGroup(groupId: String): BlockerConfig {
        return updateConfig { current ->
            current.copy(appGroups = current.appGroups.filterNot { it.id == groupId })
        }
    }

    fun upsertUsageLimit(rule: UsageLimitRule): BlockerConfig {
        return updateConfig { current ->
            val next = current.usageLimits.toMutableList()
            val index = next.indexOfFirst { it.id == rule.id }
            if (index >= 0) {
                next[index] = rule
            } else {
                next.add(rule)
            }
            current.copy(usageLimits = next)
        }
    }

    fun deleteUsageLimit(ruleId: String): BlockerConfig {
        return updateConfig { current ->
            current.copy(usageLimits = current.usageLimits.filterNot { it.id == ruleId })
        }
    }

    fun setUsageLimitEnabled(ruleId: String, enabled: Boolean): BlockerConfig {
        return updateConfig { current ->
            current.copy(
                usageLimits = current.usageLimits.map { rule ->
                    if (rule.id == ruleId) rule.copy(enabled = enabled) else rule
                },
            )
        }
    }

    fun setScheduleEnabled(scheduleId: String, enabled: Boolean): BlockerConfig {
        return updateConfig { current ->
            current.copy(
                schedules = current.schedules.map { schedule ->
                    if (schedule.id == scheduleId) schedule.copy(enabled = enabled) else schedule
                },
            )
        }
    }

    fun startBreak(
        scheduleIds: Collection<String>,
        durationMinutes: Int,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): BlockerConfig {
        if (scheduleIds.isEmpty() || durationMinutes <= 0) return getConfig()
        val untilMs = nowEpochMs + durationMinutes * 60_000L
        return updateConfig { current ->
            val nextStates = current.breakStates.toMutableMap()
            for (id in scheduleIds) {
                if (id.isNotBlank()) {
                    nextStates[id] = ScheduleBreakState(
                        activeBreakUntilEpochMs = untilMs,
                        lastBreakEndedAtEpochMs = untilMs,
                    )
                }
            }
            current.copy(breakStates = nextStates)
        }
    }

    fun endBreak(
        scheduleId: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): BlockerConfig {
        return updateConfig { current ->
            val existing = current.breakStates[scheduleId] ?: return@updateConfig current
            if (existing.activeBreakUntilEpochMs <= nowEpochMs) return@updateConfig current
            val nextStates = current.breakStates.toMutableMap()
            nextStates[scheduleId] = existing.copy(
                activeBreakUntilEpochMs = nowEpochMs,
                lastBreakEndedAtEpochMs = nowEpochMs,
            )
            current.copy(breakStates = nextStates)
        }
    }

    fun endAllActiveBreaks(nowEpochMs: Long = System.currentTimeMillis()): BlockerConfig {
        return updateConfig { current ->
            val nextStates = current.breakStates.mapValues { (_, state) ->
                if (state.activeBreakUntilEpochMs > nowEpochMs) {
                    state.copy(
                        activeBreakUntilEpochMs = nowEpochMs,
                        lastBreakEndedAtEpochMs = nowEpochMs,
                    )
                } else {
                    state
                }
            }
            current.copy(breakStates = nextStates)
        }
    }

    fun updateTamperConfig(transform: (TamperConfig) -> TamperConfig): BlockerConfig {
        return updateConfig { current ->
            current.copy(tamperConfig = transform(current.tamperConfig))
        }
    }

    fun enableTamperProtection(
        passcode: String,
        blockDev: Boolean,
        blockDateTime: Boolean,
        blockLanguage: Boolean,
        blockAppStores: Boolean = false,
    ): BlockerConfig {
        val hashed = PasscodeHasher.hash(passcode)
        return updateTamperConfig { current ->
            TamperConfig(
                enabled = true,
                passcodeHash = hashed.hashBase64,
                passcodeSalt = hashed.saltBase64,
                blockDeveloperOptions = blockDev,
                blockDateAndTime = blockDateTime,
                blockLanguageSettings = blockLanguage,
                blockAppStores = blockAppStores,
                guardDuringActiveLock = current.guardDuringActiveLock,
            )
        }
    }

    fun disableTamperProtection(): BlockerConfig {
        return updateTamperConfig { current ->
            TamperConfig(guardDuringActiveLock = current.guardDuringActiveLock)
        }
    }

    fun recordFailedPasscodeAttempt(nowEpochMs: Long = System.currentTimeMillis()): BlockerConfig {
        return updateTamperConfig { current ->
            PasscodeThrottle.recordFailure(current, nowEpochMs)
        }
    }

    fun resetFailedPasscodeAttempts(): BlockerConfig {
        return updateTamperConfig { current ->
            if (current.failedPasscodeAttempts == 0 && current.passcodeLockoutUntilEpochMs == 0L) {
                current
            } else {
                PasscodeThrottle.recordSuccess(current)
            }
        }
    }

    fun startQuickLock(
        blockedPackages: Set<String>,
        blockMode: BlockMode = BlockMode.BLOCKLIST,
        durationMinutes: Int,
        nowEpochMs: Long = System.currentTimeMillis(),
        blockedWebsites: Set<String> = emptySet(),
        allowEssentialApps: Boolean = true,
    ): BlockerConfig {
        if ((blockMode == BlockMode.BLOCKLIST && blockedPackages.isEmpty() && blockedWebsites.isEmpty()) ||
            durationMinutes !in QuickLockSession.MIN_DURATION_MINUTES..QuickLockSession.MAX_DURATION_MINUTES
        ) {
            return getConfig()
        }
        val endsAtMs = nowEpochMs + durationMinutes * 60_000L
        return updateConfig { current ->
            current.copy(
                quickLock = QuickLockSession(
                    blockedPackages = blockedPackages.toSet(),
                    blockedWebsites = blockedWebsites.toSet(),
                    blockMode = blockMode,
                    allowEssentialApps = allowEssentialApps,
                    endsAtEpochMs = endsAtMs,
                ),
            )
        }
    }

    fun tightenQuickLock(
        packages: Set<String>,
        blockMode: BlockMode,
        endsAtEpochMs: Long,
        blockedWebsites: Set<String> = emptySet(),
        allowEssentialApps: Boolean = true,
    ): BlockerConfig {
        return updateConfig { current ->
            current.copy(
                quickLock = QuickLockSession(
                    blockedPackages = packages.toSet(),
                    blockedWebsites = blockedWebsites.toSet(),
                    blockMode = blockMode,
                    allowEssentialApps = allowEssentialApps,
                    endsAtEpochMs = endsAtEpochMs,
                ),
            )
        }
    }

    fun stopQuickLock(): BlockerConfig {
        return updateConfig { current ->
            current.copy(quickLock = null)
        }
    }

    fun setWatchdogAlertsEnabled(enabled: Boolean): BlockerConfig {
        return updateConfig { current ->
            current.copy(watchdogAlertsEnabled = enabled)
        }
    }

    fun setPreStartLockMinutes(minutes: Int): BlockerConfig {
        return updateConfig { current ->
            current.copy(
                preStartLockMinutes = minutes.coerceIn(0, BlockerConfig.MAX_PRE_START_LOCK_MINUTES),
            )
        }
    }

    fun setGuardDuringActiveLock(enabled: Boolean): BlockerConfig {
        return updateTamperConfig { current ->
            current.copy(guardDuringActiveLock = enabled)
        }
    }

    fun setHideBlockedNotifications(enabled: Boolean): BlockerConfig {
        return updateConfig { current ->
            current.copy(hideBlockedNotifications = enabled)
        }
    }

    fun setEnableDndDuringLock(enabled: Boolean): BlockerConfig {
        return updateConfig { current ->
            current.copy(enableDndDuringLock = enabled)
        }
    }

    fun addListener(listener: (BlockerConfig) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (BlockerConfig) -> Unit) {
        listeners.remove(listener)
    }

    companion object {
        private const val PREFS_NAME = "focrypt_config"
        private const val KEY_CONFIG_JSON = "config_json"
    }
}
