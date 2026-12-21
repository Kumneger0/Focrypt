package com.focrypt.app.data

import com.focrypt.app.domain.AppGroup
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.QuickLockSession
import com.focrypt.app.domain.ScheduleBreakState
import com.focrypt.app.domain.TamperConfig
import com.focrypt.app.domain.UsageLimitRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class ConfigSerializerTest {

    @Test
    fun roundTripPreservesPerSchedulePackagesTamperAndBreakStates() {
        val original = BlockerConfig(
            schedules = listOf(
                BlockSchedule(
                    id = "s1",
                    name = "Morning",
                    enabled = true,
                    daysOfWeek = BlockSchedule.WEEKDAYS,
                    startMinuteOfDay = 9 * 60,
                    endMinuteOfDay = 12 * 60,
                    blockedPackages = setOf("com.example.instagram", "com.example.tiktok"),
                    blockedWebsites = setOf("youtube.com", "reddit.com"),
                    breakDurationMinutes = 10,
                    breakIntervalMinutes = 60,
                ),
                BlockSchedule(
                    id = "s2",
                    name = "Evening",
                    enabled = false,
                    daysOfWeek = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY),
                    startMinuteOfDay = 20 * 60,
                    endMinuteOfDay = 23 * 60,
                    blockedPackages = setOf("com.example.youtube"),
                ),
            ),
            tamperConfig = TamperConfig(
                enabled = true,
                passcodeHash = "hashBase64==",
                passcodeSalt = "saltBase64==",
                blockDeveloperOptions = true,
                blockDateAndTime = false,
                blockLanguageSettings = true,
                blockAppStores = true,
                guardDuringActiveLock = false,
                failedPasscodeAttempts = 3,
                passcodeLockoutUntilEpochMs = 1_700_000_999_000L,
            ),
            breakStates = mapOf(
                "s1" to ScheduleBreakState(
                    activeBreakUntilEpochMs = 1_700_000_600_000L,
                    lastBreakEndedAtEpochMs = 1_700_000_600_000L,
                ),
            ),
            quickLock = QuickLockSession(
                blockedPackages = setOf("com.example.reddit"),
                blockedWebsites = setOf("x.com"),
                endsAtEpochMs = 1_700_003_600_000L,
            ),
            watchdogAlertsEnabled = true,
            preStartLockMinutes = 60,
            usageLimits = listOf(
                UsageLimitRule(
                    id = "u1",
                    name = "Social Cap",
                    enabled = true,
                    targetPackages = setOf("com.example.instagram"),
                    dailyTimeLimitMinutes = 30,
                    dailyOpenLimit = 5,
                ),
            ),
            hideBlockedNotifications = true,
            enableDndDuringLock = true,
        )

        val json = ConfigSerializer.serialize(original)
        val restored = ConfigSerializer.deserialize(json)

        assertEquals(original, restored)
    }

    @Test
    fun legacyGlobalBlockedPackagesMigrateOntoSchedulesWithoutOwnPackageList() {
        val v3Json = """
            {
              "schemaVersion": 3,
              "blockedPackages": ["com.example.legacy1", "com.example.legacy2"],
              "schedules": [
                {
                  "id": "legacy-sched",
                  "name": "Work",
                  "enabled": true,
                  "daysOfWeek": ["MONDAY"],
                  "startMinuteOfDay": 540,
                  "endMinuteOfDay": 1020
                }
              ]
            }
        """.trimIndent()

        val parsed = ConfigSerializer.deserialize(v3Json)
        assertEquals(1, parsed.schedules.size)
        assertEquals(
            setOf("com.example.legacy1", "com.example.legacy2"),
            parsed.schedules.single().blockedPackages,
        )
        assertEquals(TamperConfig(), parsed.tamperConfig)
        assertEquals(emptyMap<String, ScheduleBreakState>(), parsed.breakStates)
    }

    @Test
    fun emptyConfigRoundTripsCleanly() {
        val empty = BlockerConfig()
        val restored = ConfigSerializer.deserialize(ConfigSerializer.serialize(empty))
        assertEquals(empty, restored)
    }

    @Test
    fun nullBlankAndCorruptJsonFallBackToEmptyConfig() {
        assertEquals(BlockerConfig(), ConfigSerializer.deserialize(null))
        assertEquals(BlockerConfig(), ConfigSerializer.deserialize(""))
        assertEquals(BlockerConfig(), ConfigSerializer.deserialize("   "))
        assertEquals(BlockerConfig(), ConfigSerializer.deserialize("{not valid json"))
    }

    @Test
    fun invalidScheduleEntriesAreSkippedWithoutDroppingValidEntries() {
        val raw = """
            {
              "schemaVersion": 4,
              "schedules": [
                {
                  "id": "",
                  "name": "Missing Id",
                  "enabled": true,
                  "daysOfWeek": ["MONDAY"],
                  "startMinuteOfDay": 60,
                  "endMinuteOfDay": 120
                },
                {
                  "id": "bad-minute",
                  "name": "Bad Minute",
                  "enabled": true,
                  "daysOfWeek": ["MONDAY"],
                  "startMinuteOfDay": 1500,
                  "endMinuteOfDay": 120
                },
                {
                  "id": "valid-1",
                  "name": "Valid",
                  "enabled": true,
                  "daysOfWeek": ["MONDAY", "NOT_A_DAY", "WEDNESDAY"],
                  "startMinuteOfDay": 540,
                  "endMinuteOfDay": 1020,
                  "blockedPackages": ["com.valid.app", "", "   "]
                }
              ]
            }
        """.trimIndent()

        val parsed = ConfigSerializer.deserialize(raw)
        assertEquals(1, parsed.schedules.size)
        val valid = parsed.schedules.single()
        assertEquals("valid-1", valid.id)
        assertEquals(setOf("com.valid.app"), valid.blockedPackages)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), valid.daysOfWeek)
        assertEquals(540, valid.startMinuteOfDay)
        assertEquals(1020, valid.endMinuteOfDay)
    }

    @Test
    fun backupExportExcludesTamperCredentialsAndBreakStatesAndRestoresCleanly() {
        val original = BlockerConfig(
            schedules = listOf(
                BlockSchedule(
                    id = "s1",
                    name = "Morning",
                    enabled = true,
                    daysOfWeek = BlockSchedule.WEEKDAYS,
                    startMinuteOfDay = 8 * 60,
                    endMinuteOfDay = 12 * 60,
                    blockedPackages = setOf("com.example.instagram"),
                    breakDurationMinutes = 10,
                    breakIntervalMinutes = 60,
                ),
            ),
            tamperConfig = TamperConfig(
                enabled = true,
                passcodeHash = "secretHash==",
                passcodeSalt = "secretSalt==",
            ),
            breakStates = mapOf(
                "s1" to ScheduleBreakState(1_700_000_600_000L, 1_700_000_600_000L),
            ),
            usageLimits = listOf(
                UsageLimitRule(
                    id = "u1",
                    name = "Daily Cap",
                    enabled = true,
                    targetPackages = setOf("com.example.youtube"),
                    dailyTimeLimitMinutes = 25,
                    dailyOpenLimit = 4,
                ),
            ),
        )

        val backupJson = ConfigSerializer.serializeBackup(original)
        assertFalse(backupJson.contains("secretHash"))
        assertFalse(backupJson.contains("secretSalt"))
        assertFalse(backupJson.contains("breakStates"))

        val parsed = ConfigSerializer.deserializeBackup(backupJson)
        assertTrue(parsed is BackupParseResult.Success)
        assertEquals(original.schedules, (parsed as BackupParseResult.Success).schedules)
        assertEquals(original.usageLimits, parsed.usageLimits)
    }

    @Test
    fun backupDeserializeRejectsCorruptOrMissingSchedulesJson() {
        assertEquals(BackupParseResult.Invalid, ConfigSerializer.deserializeBackup(null))
        assertEquals(BackupParseResult.Invalid, ConfigSerializer.deserializeBackup(""))
        assertEquals(BackupParseResult.Invalid, ConfigSerializer.deserializeBackup("{bad json"))
        assertEquals(BackupParseResult.Invalid, ConfigSerializer.deserializeBackup("""{"schemaVersion":4}"""))
        assertEquals(
            BackupParseResult.Invalid,
            ConfigSerializer.deserializeBackup("""{"schedules":[{"id":""}]}"""),
        )
    }

    @Test
    fun backupDeserializeMigratesLegacyGlobalBlockedPackages() {
        val legacyJson = """
            {
              "schemaVersion": 3,
              "blockedPackages": ["com.example.legacy"],
              "schedules": [
                {
                  "id": "s1",
                  "name": "Focus",
                  "enabled": true,
                  "daysOfWeek": ["TUESDAY"],
                  "startMinuteOfDay": 540,
                  "endMinuteOfDay": 1020
                }
              ]
            }
        """.trimIndent()

        val parsed = ConfigSerializer.deserializeBackup(legacyJson)
        assertTrue(parsed is BackupParseResult.Success)
        val restored = (parsed as BackupParseResult.Success).schedules.single()
        assertEquals(setOf("com.example.legacy"), restored.blockedPackages)
    }

    @Test
    fun breaksExceedingOneThirdRatioFallBackToDisabledOnDeserializeAndRestore() {
        val overLimitJson = """
            {
              "schemaVersion": 4,
              "schedules": [
                {
                  "id": "over-limit",
                  "name": "Over Limit",
                  "enabled": true,
                  "daysOfWeek": ["MONDAY"],
                  "startMinuteOfDay": 540,
                  "endMinuteOfDay": 1020,
                  "breakDurationMinutes": 15,
                  "breakIntervalMinutes": 30
                },
                {
                  "id": "too-short-interval",
                  "name": "Short Interval",
                  "enabled": true,
                  "daysOfWeek": ["TUESDAY"],
                  "startMinuteOfDay": 540,
                  "endMinuteOfDay": 1020,
                  "breakDurationMinutes": 1,
                  "breakIntervalMinutes": 2
                }
              ]
            }
        """.trimIndent()

        val config = ConfigSerializer.deserialize(overLimitJson)
        assertEquals(2, config.schedules.size)
        assertEquals(0, config.schedules[0].breakDurationMinutes)
        assertEquals(0, config.schedules[0].breakIntervalMinutes)
        assertEquals(0, config.schedules[1].breakDurationMinutes)
        assertEquals(0, config.schedules[1].breakIntervalMinutes)

        val backup = ConfigSerializer.deserializeBackup(overLimitJson)
        assertTrue(backup is BackupParseResult.Success)
        val restored = (backup as BackupParseResult.Success).schedules
        assertEquals(2, restored.size)
        assertEquals(0, restored[0].breakDurationMinutes)
        assertEquals(0, restored[0].breakIntervalMinutes)
        assertEquals(0, restored[1].breakDurationMinutes)
        assertEquals(0, restored[1].breakIntervalMinutes)
    }

    @Test
    fun legacyTemporaryUnlockFieldIsIgnoredAndConfigRemainsLocked() {
        val legacyJson = """
            {
              "schemaVersion": 4,
              "schedules": [],
              "tamper": {
                "enabled": true,
                "passcodeHash": "hashBase64==",
                "passcodeSalt": "saltBase64==",
                "allowTightenWithoutPasscode": false,
                "temporaryUnlockUntilEpochMs": 9999999999999
              }
            }
        """.trimIndent()

        val restored = ConfigSerializer.deserialize(legacyJson)
        assertTrue(restored.tamperConfig.isConfigured())
        assertTrue(restored.tamperConfig.isLocked())
        assertTrue(restored.tamperConfig.guardDuringActiveLock)
        assertEquals(BlockerConfig.DEFAULT_PRE_START_LOCK_MINUTES, restored.preStartLockMinutes)
    }

    @Test
    fun emptyAllowlistQuickLockSurvivesNormalizationAndSerialization() {
        val original = BlockerConfig(
            quickLock = QuickLockSession(
                blockedPackages = emptySet(),
                blockMode = BlockMode.ALLOWLIST,
                endsAtEpochMs = 1_700_003_600_000L,
            ),
        ).normalized()

        val restored = ConfigSerializer.deserialize(ConfigSerializer.serialize(original))
        assertEquals(original, restored)
        assertEquals(BlockMode.ALLOWLIST, restored.quickLock?.blockMode)
    }

    @Test
    fun allowEssentialAppsRoundTripsAndDefaultsToTrueForLegacyJson() {
        val schedule = BlockSchedule(
            id = "s-allow",
            name = "Focus",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("org.telegram.messenger"),
            blockMode = BlockMode.ALLOWLIST,
            allowEssentialApps = false,
        )
        val config = BlockerConfig(
            schedules = listOf(schedule),
            quickLock = QuickLockSession(
                blockedPackages = setOf("org.telegram.messenger"),
                blockMode = BlockMode.ALLOWLIST,
                allowEssentialApps = false,
                endsAtEpochMs = 1_700_003_600_000L,
            ),
        )
        val restored = ConfigSerializer.deserialize(ConfigSerializer.serialize(config))
        assertEquals(false, restored.schedules.single().allowEssentialApps)
        assertEquals(false, restored.quickLock?.allowEssentialApps)

        val backupParsed = ConfigSerializer.deserializeBackup(ConfigSerializer.serializeBackup(config))
        assertTrue(backupParsed is BackupParseResult.Success)
        assertEquals(false, (backupParsed as BackupParseResult.Success).schedules.single().allowEssentialApps)

        val legacyWithoutFlag = """
            {
              "schemaVersion": 4,
              "schedules": [
                {
                  "id": "legacy-allow",
                  "name": "Legacy Allowlist",
                  "enabled": true,
                  "daysOfWeek": ["MONDAY"],
                  "startMinuteOfDay": 540,
                  "endMinuteOfDay": 720,
                  "blockedPackages": ["org.telegram.messenger"],
                  "blockMode": "ALLOWLIST"
                }
              ],
              "quickLock": {
                "blockedPackages": ["org.telegram.messenger"],
                "blockMode": "ALLOWLIST",
                "endsAtEpochMs": 1700003600000
              }
            }
        """.trimIndent()
        val legacyRestored = ConfigSerializer.deserialize(legacyWithoutFlag)
        assertEquals(true, legacyRestored.schedules.single().allowEssentialApps)
        assertEquals(true, legacyRestored.quickLock?.allowEssentialApps)
    }

    @Test
    fun roundTripsAppGroupsInConfigAndBackupAndHandlesLegacyBackups() {
        val social = AppGroup(
            id = "g-social",
            name = "Social Media",
            packages = setOf("com.instagram.android", "com.zhiliaoapp.musically"),
        )
        val games = AppGroup(
            id = "g-games",
            name = "Games",
            packages = setOf("com.example.game"),
        )
        val messyConfig = BlockerConfig(
            appGroups = listOf(
                social.copy(name = "  Social Media  ", packages = setOf("com.instagram.android", "", "com.zhiliaoapp.musically")),
                games,
                AppGroup(id = "g-empty-name", name = "   ", packages = setOf("com.example.a")),
                AppGroup(id = "g-empty-pkgs", name = "Empty", packages = emptySet()),
                AppGroup(id = "   ", name = "No ID", packages = setOf("com.example.b")),
            ),
        ).normalized()

        assertEquals(listOf(social, games), messyConfig.appGroups)

        val restored = ConfigSerializer.deserialize(ConfigSerializer.serialize(messyConfig))
        assertEquals(listOf(social, games), restored.appGroups)

        val backupJson = ConfigSerializer.serializeBackup(messyConfig)
        val backupParsed = ConfigSerializer.deserializeBackup(backupJson)
        assertTrue(backupParsed is BackupParseResult.Success)
        assertEquals(listOf(social, games), (backupParsed as BackupParseResult.Success).appGroups)

        val legacyBackupWithoutGroups = """
            {
              "schemaVersion": 4,
              "backupFormat": "focrypt-schedules",
              "schedules": []
            }
        """.trimIndent()
        val legacyParsed = ConfigSerializer.deserializeBackup(legacyBackupWithoutGroups)
        assertTrue(legacyParsed is BackupParseResult.Success)
        assertEquals(null, (legacyParsed as BackupParseResult.Success).appGroups)
    }
}
