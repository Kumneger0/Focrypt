package com.focrypt.app.data

import com.focrypt.app.domain.AppGroup
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.QuickLockSession
import com.focrypt.app.domain.ScheduleBreakState
import com.focrypt.app.domain.TamperConfig
import com.focrypt.app.domain.UsageLimitRule
import com.focrypt.app.domain.WebsiteMatcher
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek

sealed class BackupParseResult {
    data class Success(
        val schedules: List<BlockSchedule>,
        val usageLimits: List<UsageLimitRule> = emptyList(),
        val appGroups: List<AppGroup>? = null,
    ) : BackupParseResult()
    data object Invalid : BackupParseResult()
}

object ConfigSerializer {
    private const val SCHEMA_VERSION = 4
    private const val BACKUP_FORMAT_VALUE = "focrypt-schedules"

    private const val KEY_SCHEMA_VERSION = "schemaVersion"
    private const val KEY_BACKUP_FORMAT = "backupFormat"
    private const val KEY_BLOCKED_PACKAGES = "blockedPackages"
    private const val KEY_BLOCKED_WEBSITES = "blockedWebsites"
    private const val KEY_BLOCK_MODE = "blockMode"
    private const val KEY_ALLOW_ESSENTIAL_APPS = "allowEssentialApps"
    private const val KEY_SCHEDULES = "schedules"
    private const val KEY_USAGE_LIMITS = "usageLimits"
    private const val KEY_TAMPER = "tamper"
    private const val KEY_BREAK_STATES = "breakStates"
    private const val KEY_QUICK_LOCK = "quickLock"
    private const val KEY_QUICK_LOCK_ENDS_AT = "endsAtEpochMs"
    private const val KEY_WATCHDOG_ALERTS_ENABLED = "watchdogAlertsEnabled"
    private const val KEY_PRE_START_LOCK_MINUTES = "preStartLockMinutes"
    private const val KEY_HIDE_BLOCKED_NOTIFICATIONS = "hideBlockedNotifications"
    private const val KEY_ENABLE_DND_DURING_LOCK = "enableDndDuringLock"
    private const val KEY_APP_GROUPS = "appGroups"
    private const val KEY_PACKAGES = "packages"

    private const val KEY_TARGET_PACKAGES = "targetPackages"
    private const val KEY_DAILY_TIME_LIMIT_MINUTES = "dailyTimeLimitMinutes"
    private const val KEY_DAILY_OPEN_LIMIT = "dailyOpenLimit"

    private const val KEY_ID = "id"
    private const val KEY_NAME = "name"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DAYS_OF_WEEK = "daysOfWeek"
    private const val KEY_START_MINUTE = "startMinuteOfDay"
    private const val KEY_END_MINUTE = "endMinuteOfDay"
    private const val KEY_BREAK_DURATION = "breakDurationMinutes"
    private const val KEY_BREAK_INTERVAL = "breakIntervalMinutes"

    private const val KEY_PASSCODE_HASH = "passcodeHash"
    private const val KEY_PASSCODE_SALT = "passcodeSalt"
    private const val KEY_BLOCK_DEV_OPTIONS = "blockDeveloperOptions"
    private const val KEY_BLOCK_DATE_TIME = "blockDateAndTime"
    private const val KEY_BLOCK_LANGUAGE = "blockLanguageSettings"
    private const val KEY_BLOCK_APP_STORES = "blockAppStores"
    private const val KEY_GUARD_DURING_ACTIVE_LOCK = "guardDuringActiveLock"
    private const val KEY_FAILED_PASSCODE_ATTEMPTS = "failedPasscodeAttempts"
    private const val KEY_PASSCODE_LOCKOUT_UNTIL = "passcodeLockoutUntilEpochMs"

    private const val KEY_ACTIVE_BREAK_UNTIL = "activeBreakUntilEpochMs"
    private const val KEY_LAST_BREAK_ENDED = "lastBreakEndedAtEpochMs"

    fun serialize(config: BlockerConfig): String {
        val root = JSONObject()
        root.put(KEY_SCHEMA_VERSION, SCHEMA_VERSION)
        root.put(KEY_SCHEDULES, serializeSchedules(config.schedules))
        root.put(KEY_USAGE_LIMITS, serializeUsageLimits(config.usageLimits))

        val tamperObj = JSONObject()
        val tamper = config.tamperConfig
        tamperObj.put(KEY_ENABLED, tamper.enabled)
        tamperObj.put(KEY_PASSCODE_HASH, tamper.passcodeHash)
        tamperObj.put(KEY_PASSCODE_SALT, tamper.passcodeSalt)
        tamperObj.put(KEY_BLOCK_DEV_OPTIONS, tamper.blockDeveloperOptions)
        tamperObj.put(KEY_BLOCK_DATE_TIME, tamper.blockDateAndTime)
        tamperObj.put(KEY_BLOCK_LANGUAGE, tamper.blockLanguageSettings)
        tamperObj.put(KEY_BLOCK_APP_STORES, tamper.blockAppStores)
        tamperObj.put(KEY_GUARD_DURING_ACTIVE_LOCK, tamper.guardDuringActiveLock)
        tamperObj.put(KEY_FAILED_PASSCODE_ATTEMPTS, tamper.failedPasscodeAttempts)
        tamperObj.put(KEY_PASSCODE_LOCKOUT_UNTIL, tamper.passcodeLockoutUntilEpochMs)
        root.put(KEY_TAMPER, tamperObj)

        val breakStatesObj = JSONObject()
        for ((scheduleId, state) in config.breakStates) {
            if (scheduleId.isBlank()) continue
            val stateObj = JSONObject()
            stateObj.put(KEY_ACTIVE_BREAK_UNTIL, state.activeBreakUntilEpochMs)
            stateObj.put(KEY_LAST_BREAK_ENDED, state.lastBreakEndedAtEpochMs)
            breakStatesObj.put(scheduleId, stateObj)
        }
        root.put(KEY_BREAK_STATES, breakStatesObj)

        val quickLock = config.quickLock
        if (quickLock != null && quickLock.endsAtEpochMs > 0L &&
            (quickLock.blockMode == BlockMode.ALLOWLIST ||
                quickLock.blockedPackages.isNotEmpty() ||
                quickLock.blockedWebsites.isNotEmpty())
        ) {
            val quickLockObj = JSONObject()
            val pkgsArray = JSONArray()
            for (pkg in quickLock.blockedPackages) {
                if (pkg.isNotBlank()) pkgsArray.put(pkg)
            }
            quickLockObj.put(KEY_BLOCKED_PACKAGES, pkgsArray)
            val sitesArray = JSONArray()
            for (site in quickLock.blockedWebsites) {
                if (site.isNotBlank()) sitesArray.put(site)
            }
            quickLockObj.put(KEY_BLOCKED_WEBSITES, sitesArray)
            quickLockObj.put(KEY_BLOCK_MODE, quickLock.blockMode.name)
            quickLockObj.put(KEY_ALLOW_ESSENTIAL_APPS, quickLock.allowEssentialApps)
            quickLockObj.put(KEY_QUICK_LOCK_ENDS_AT, quickLock.endsAtEpochMs)
            root.put(KEY_QUICK_LOCK, quickLockObj)
        }

        root.put(KEY_WATCHDOG_ALERTS_ENABLED, config.watchdogAlertsEnabled)
        root.put(KEY_PRE_START_LOCK_MINUTES, config.preStartLockMinutes)
        root.put(KEY_HIDE_BLOCKED_NOTIFICATIONS, config.hideBlockedNotifications)
        root.put(KEY_ENABLE_DND_DURING_LOCK, config.enableDndDuringLock)
        root.put(KEY_APP_GROUPS, serializeAppGroups(config.appGroups))

        return root.toString()
    }

    /**
     * Exports schedules, blocked apps, and break rules as human-readable JSON.
     * Deliberately excludes Tamper Protection credentials and ephemeral break states.
     */
    fun serializeBackup(config: BlockerConfig): String {
        val root = JSONObject()
        root.put(KEY_SCHEMA_VERSION, SCHEMA_VERSION)
        root.put(KEY_BACKUP_FORMAT, BACKUP_FORMAT_VALUE)
        root.put(KEY_SCHEDULES, serializeSchedules(config.schedules))
        root.put(KEY_USAGE_LIMITS, serializeUsageLimits(config.usageLimits))
        root.put(KEY_APP_GROUPS, serializeAppGroups(config.appGroups))
        return root.toString(2)
    }

    fun deserializeBackup(raw: String?): BackupParseResult {
        if (raw.isNullOrBlank()) return BackupParseResult.Invalid
        return try {
            val root = JSONObject(raw)
            val schedulesArray = root.optJSONArray(KEY_SCHEDULES) ?: return BackupParseResult.Invalid
            val legacyPackages = parseStringSet(root.optJSONArray(KEY_BLOCKED_PACKAGES))
            val schedules = ArrayList<BlockSchedule>(schedulesArray.length())
            for (i in 0 until schedulesArray.length()) {
                val obj = schedulesArray.optJSONObject(i) ?: continue
                parseSchedule(obj, legacyPackages)?.let { schedules.add(it) }
            }
            if (schedulesArray.length() > 0 && schedules.isEmpty()) {
                return BackupParseResult.Invalid
            }
            val usageLimits = parseUsageLimits(root.optJSONArray(KEY_USAGE_LIMITS))
            val appGroups = if (root.has(KEY_APP_GROUPS)) {
                parseAppGroups(root.optJSONArray(KEY_APP_GROUPS))
            } else {
                null
            }
            BackupParseResult.Success(schedules.toList(), usageLimits, appGroups)
        } catch (_: Exception) {
            BackupParseResult.Invalid
        }
    }

    fun deserialize(raw: String?): BlockerConfig {
        if (raw.isNullOrBlank()) return BlockerConfig()

        return try {
            val root = JSONObject(raw)
            val legacyPackages = parseStringSet(root.optJSONArray(KEY_BLOCKED_PACKAGES))

            val schedules = ArrayList<BlockSchedule>()
            val schedulesArray = root.optJSONArray(KEY_SCHEDULES)
            if (schedulesArray != null) {
                for (i in 0 until schedulesArray.length()) {
                    val obj = schedulesArray.optJSONObject(i) ?: continue
                    parseSchedule(obj, legacyPackages)?.let { schedules.add(it) }
                }
            }

            val usageLimits = parseUsageLimits(root.optJSONArray(KEY_USAGE_LIMITS))
            val tamperConfig = parseTamperConfig(root.optJSONObject(KEY_TAMPER))
            val breakStates = parseBreakStates(root.optJSONObject(KEY_BREAK_STATES))
            val quickLock = parseQuickLock(root.optJSONObject(KEY_QUICK_LOCK))
            val watchdogAlerts = root.optBoolean(KEY_WATCHDOG_ALERTS_ENABLED, false)
            val preStartLockMinutes = root.optInt(
                KEY_PRE_START_LOCK_MINUTES,
                BlockerConfig.DEFAULT_PRE_START_LOCK_MINUTES,
            ).coerceIn(0, BlockerConfig.MAX_PRE_START_LOCK_MINUTES)
            val hideBlockedNotifications = root.optBoolean(KEY_HIDE_BLOCKED_NOTIFICATIONS, false)
            val enableDndDuringLock = root.optBoolean(KEY_ENABLE_DND_DURING_LOCK, false)
            val appGroups = parseAppGroups(root.optJSONArray(KEY_APP_GROUPS))

            BlockerConfig(
                schedules = schedules.toList(),
                tamperConfig = tamperConfig,
                breakStates = breakStates,
                quickLock = quickLock,
                watchdogAlertsEnabled = watchdogAlerts,
                preStartLockMinutes = preStartLockMinutes,
                usageLimits = usageLimits,
                hideBlockedNotifications = hideBlockedNotifications,
                enableDndDuringLock = enableDndDuringLock,
                appGroups = appGroups,
            )
        } catch (_: Exception) {
            BlockerConfig()
        }
    }

    private fun serializeSchedules(schedules: List<BlockSchedule>): JSONArray {
        val schedulesArray = JSONArray()
        for (schedule in schedules) {
            val obj = JSONObject()
            obj.put(KEY_ID, schedule.id)
            obj.put(KEY_NAME, schedule.name)
            obj.put(KEY_ENABLED, schedule.enabled)

            val daysArray = JSONArray()
            for (day in DayOfWeek.entries) {
                if (day in schedule.daysOfWeek) {
                    daysArray.put(day.name)
                }
            }
            obj.put(KEY_DAYS_OF_WEEK, daysArray)
            obj.put(KEY_START_MINUTE, schedule.startMinuteOfDay)
            obj.put(KEY_END_MINUTE, schedule.endMinuteOfDay)

            val packagesArray = JSONArray()
            for (pkg in schedule.blockedPackages) {
                if (pkg.isNotBlank()) {
                    packagesArray.put(pkg)
                }
            }
            obj.put(KEY_BLOCKED_PACKAGES, packagesArray)
            val websitesArray = JSONArray()
            for (site in schedule.blockedWebsites) {
                if (site.isNotBlank()) {
                    websitesArray.put(site)
                }
            }
            obj.put(KEY_BLOCKED_WEBSITES, websitesArray)
            obj.put(KEY_BLOCK_MODE, schedule.blockMode.name)
            obj.put(KEY_ALLOW_ESSENTIAL_APPS, schedule.allowEssentialApps)

            obj.put(KEY_BREAK_DURATION, schedule.breakDurationMinutes)
            obj.put(KEY_BREAK_INTERVAL, schedule.breakIntervalMinutes)
            schedulesArray.put(obj)
        }
        return schedulesArray
    }

    private fun serializeUsageLimits(rules: List<UsageLimitRule>): JSONArray {
        val array = JSONArray()
        for (rule in rules) {
            val obj = JSONObject()
            obj.put(KEY_ID, rule.id)
            obj.put(KEY_NAME, rule.name)
            obj.put(KEY_ENABLED, rule.enabled)
            val pkgsArray = JSONArray()
            for (pkg in rule.targetPackages) {
                if (pkg.isNotBlank()) pkgsArray.put(pkg)
            }
            obj.put(KEY_TARGET_PACKAGES, pkgsArray)
            obj.put(KEY_DAILY_TIME_LIMIT_MINUTES, rule.dailyTimeLimitMinutes)
            obj.put(KEY_DAILY_OPEN_LIMIT, rule.dailyOpenLimit)
            array.put(obj)
        }
        return array
    }

    private fun parseUsageLimits(array: JSONArray?): List<UsageLimitRule> {
        if (array == null) return emptyList()
        val result = ArrayList<UsageLimitRule>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString(KEY_ID, "")
            if (id.isBlank()) continue
            val name = obj.optString(KEY_NAME, "")
            val enabled = obj.optBoolean(KEY_ENABLED, true)
            val targets = parseStringSet(obj.optJSONArray(KEY_TARGET_PACKAGES))
            val timeMin = obj.optInt(KEY_DAILY_TIME_LIMIT_MINUTES, 0)
                .coerceIn(0, UsageLimitRule.MAX_DAILY_TIME_MINUTES)
            val openLimit = obj.optInt(KEY_DAILY_OPEN_LIMIT, 0)
                .coerceIn(0, UsageLimitRule.MAX_DAILY_OPENS)
            result.add(
                UsageLimitRule(
                    id = id,
                    name = name,
                    enabled = enabled,
                    targetPackages = targets,
                    dailyTimeLimitMinutes = timeMin,
                    dailyOpenLimit = openLimit,
                ),
            )
        }
        return result.toList()
    }

    private fun serializeAppGroups(groups: List<AppGroup>): JSONArray {
        val array = JSONArray()
        for (group in groups) {
            val cleanName = group.name.trim()
            if (group.id.isBlank() || cleanName.isEmpty()) continue
            val pkgsArray = JSONArray()
            for (pkg in group.packages) {
                if (pkg.isNotBlank()) pkgsArray.put(pkg)
            }
            if (pkgsArray.length() == 0) continue
            val obj = JSONObject()
            obj.put(KEY_ID, group.id)
            obj.put(KEY_NAME, cleanName)
            obj.put(KEY_PACKAGES, pkgsArray)
            array.put(obj)
        }
        return array
    }

    private fun parseAppGroups(array: JSONArray?): List<AppGroup> {
        if (array == null) return emptyList()
        val result = ArrayList<AppGroup>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString(KEY_ID, "")
            val name = obj.optString(KEY_NAME, "").trim()
            val packages = parseStringSet(obj.optJSONArray(KEY_PACKAGES))
            if (id.isBlank() || name.isEmpty() || packages.isEmpty()) continue
            result.add(
                AppGroup(
                    id = id,
                    name = name,
                    packages = packages,
                ),
            )
        }
        return result.toList()
    }

    private fun parseStringSet(array: JSONArray?): Set<String> {
        if (array == null) return emptySet()
        val result = LinkedHashSet<String>()
        for (i in 0 until array.length()) {
            val value = array.optString(i, "")
            if (value.isNotBlank()) {
                result.add(value)
            }
        }
        return result.toSet()
    }

    private fun parseTamperConfig(obj: JSONObject?): TamperConfig {
        if (obj == null) return TamperConfig()
        return TamperConfig(
            enabled = obj.optBoolean(KEY_ENABLED, false),
            passcodeHash = obj.optString(KEY_PASSCODE_HASH, ""),
            passcodeSalt = obj.optString(KEY_PASSCODE_SALT, ""),
            blockDeveloperOptions = obj.optBoolean(KEY_BLOCK_DEV_OPTIONS, true),
            blockDateAndTime = obj.optBoolean(KEY_BLOCK_DATE_TIME, true),
            blockLanguageSettings = obj.optBoolean(KEY_BLOCK_LANGUAGE, true),
            blockAppStores = obj.optBoolean(KEY_BLOCK_APP_STORES, false),
            guardDuringActiveLock = obj.optBoolean(KEY_GUARD_DURING_ACTIVE_LOCK, true),
            failedPasscodeAttempts = obj.optInt(KEY_FAILED_PASSCODE_ATTEMPTS, 0).coerceAtLeast(0),
            passcodeLockoutUntilEpochMs = obj.optLong(KEY_PASSCODE_LOCKOUT_UNTIL, 0L).coerceAtLeast(0L),
        )
    }

    private fun parseBreakStates(obj: JSONObject?): Map<String, ScheduleBreakState> {
        if (obj == null) return emptyMap()
        val result = LinkedHashMap<String, ScheduleBreakState>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val scheduleId = keys.next()
            if (scheduleId.isBlank()) continue
            val stateObj = obj.optJSONObject(scheduleId) ?: continue
            result[scheduleId] = ScheduleBreakState(
                activeBreakUntilEpochMs = stateObj.optLong(KEY_ACTIVE_BREAK_UNTIL, 0L).coerceAtLeast(0L),
                lastBreakEndedAtEpochMs = stateObj.optLong(KEY_LAST_BREAK_ENDED, 0L).coerceAtLeast(0L),
            )
        }
        return result.toMap()
    }

    private fun parseQuickLock(obj: JSONObject?): QuickLockSession? {
        if (obj == null) return null
        val packages = parseStringSet(obj.optJSONArray(KEY_BLOCKED_PACKAGES))
        val websites = parseStringSet(obj.optJSONArray(KEY_BLOCKED_WEBSITES))
            .mapNotNullTo(LinkedHashSet()) { WebsiteMatcher.normalizeEntry(it) }
            .toSet()
        val blockMode = BlockMode.valueOf(obj.optString(KEY_BLOCK_MODE, BlockMode.BLOCKLIST.name))
        val allowEssentialApps = obj.optBoolean(KEY_ALLOW_ESSENTIAL_APPS, true)
        val endsAt = obj.optLong(KEY_QUICK_LOCK_ENDS_AT, 0L).coerceAtLeast(0L)
        if (blockMode == BlockMode.BLOCKLIST && packages.isEmpty() && websites.isEmpty()) return null
        if (endsAt <= 0L) return null
        return QuickLockSession(
            blockedPackages = packages,
            blockedWebsites = websites,
            blockMode = blockMode,
            allowEssentialApps = allowEssentialApps,
            endsAtEpochMs = endsAt,
        )
    }

    private fun parseSchedule(obj: JSONObject, legacyPackages: Set<String>): BlockSchedule? {
        val id = obj.optString(KEY_ID, "")
        if (id.isBlank()) return null

        val startMinute = obj.optInt(KEY_START_MINUTE, -1)
        val endMinute = obj.optInt(KEY_END_MINUTE, -1)
        if (startMinute !in 0 until BlockSchedule.MINUTES_PER_DAY ||
            endMinute !in 0 until BlockSchedule.MINUTES_PER_DAY
        ) {
            return null
        }

        val name = obj.optString(KEY_NAME, "")
        val enabled = obj.optBoolean(KEY_ENABLED, true)

        val blockedPackages = if (obj.has(KEY_BLOCKED_PACKAGES)) {
            parseStringSet(obj.optJSONArray(KEY_BLOCKED_PACKAGES))
        } else {
            legacyPackages
        }
        val blockedWebsites = parseStringSet(obj.optJSONArray(KEY_BLOCKED_WEBSITES))
            .mapNotNullTo(LinkedHashSet()) { WebsiteMatcher.normalizeEntry(it) }
            .toSet()

        val blockMode = BlockMode.valueOf(obj.optString(KEY_BLOCK_MODE, BlockMode.BLOCKLIST.name))
        val allowEssentialApps = obj.optBoolean(KEY_ALLOW_ESSENTIAL_APPS, true)

        val rawDuration = obj.optInt(KEY_BREAK_DURATION, 0)
        val rawInterval = obj.optInt(KEY_BREAK_INTERVAL, 0)
        val validBreaks = BlockSchedule.isValidBreakRule(rawDuration, rawInterval)
        val breakDuration = if (validBreaks) rawDuration else 0
        val breakInterval = if (validBreaks) rawInterval else 0

        val days = LinkedHashSet<DayOfWeek>()
        val daysArray = obj.optJSONArray(KEY_DAYS_OF_WEEK)
        if (daysArray != null) {
            for (i in 0 until daysArray.length()) {
                val dayName = daysArray.optString(i, "")
                val parsed = parseDayOfWeek(dayName)
                if (parsed != null) {
                    days.add(parsed)
                }
            }
        }

        return BlockSchedule(
            id = id,
            name = name,
            enabled = enabled,
            daysOfWeek = days.toSet(),
            startMinuteOfDay = startMinute,
            endMinuteOfDay = endMinute,
            blockedPackages = blockedPackages,
            blockedWebsites = blockedWebsites,
            blockMode = blockMode,
            allowEssentialApps = allowEssentialApps,
            breakDurationMinutes = breakDuration,
            breakIntervalMinutes = breakInterval,
        )
    }

    private fun parseDayOfWeek(raw: String): DayOfWeek? {
        if (raw.isBlank()) return null
        return try {
            DayOfWeek.valueOf(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
