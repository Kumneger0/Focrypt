package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class BlockingDecisionEngineTest {

    private val selfPkg = "com.focrypt.app"
    private val now = ZonedDateTime.of(2026, 12, 15, 10, 30, 0, 0, ZoneId.of("UTC")) // Tuesday 10:30
    private val morningSchedule = BlockSchedule(
        id = "morning",
        name = "Morning",
        enabled = true,
        daysOfWeek = setOf(DayOfWeek.TUESDAY),
        startMinuteOfDay = 9 * 60,
        endMinuteOfDay = 12 * 60,
        blockedPackages = setOf("com.example.instagram"),
    )
    private val eveningSchedule = BlockSchedule(
        id = "evening",
        name = "Evening",
        enabled = true,
        daysOfWeek = setOf(DayOfWeek.TUESDAY),
        startMinuteOfDay = 20 * 60,
        endMinuteOfDay = 22 * 60,
        blockedPackages = setOf("com.example.youtube"),
    )

    @Test
    fun blocksOnlyAppsInCurrentlyActiveSchedules() {
        val engine = BlockingDecisionEngine(selfPackageName = selfPkg)
        val config = BlockerConfig(schedules = listOf(morningSchedule, eveningSchedule))

        // At 10:30 (Morning active, Evening inactive): Instagram blocked, YouTube allowed
        val igMorning = engine.evaluate("com.example.instagram", null, config, now)
        assertTrue(igMorning is BlockDecision.Blocked)
        assertEquals(listOf("morning"), (igMorning as BlockDecision.Blocked).activeSchedules.map { it.id })
        assertEquals(BlockSource.USER_SCHEDULE, igMorning.source)

        assertEquals(
            BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
            engine.evaluate("com.example.youtube", null, config, now),
        )

        // At 21:00 (Evening active, Morning inactive): YouTube blocked, Instagram allowed
        val eveningNow = now.withHour(21)
        val ytEvening = engine.evaluate("com.example.youtube", null, config, eveningNow)
        assertTrue(ytEvening is BlockDecision.Blocked)
        assertEquals(listOf("evening"), (ytEvening as BlockDecision.Blocked).activeSchedules.map { it.id })

        assertEquals(
            BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
            engine.evaluate("com.example.instagram", null, config, eveningNow),
        )
    }

    @Test
    fun allowsSelectedPackageWhenNoScheduleIsActive() {
        val engine = BlockingDecisionEngine(selfPackageName = selfPkg)
        val config = BlockerConfig(schedules = listOf(eveningSchedule))

        val decision = engine.evaluate("com.example.youtube", null, config, now)
        assertEquals(BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE), decision)
    }

    @Test
    fun alwaysAllowsSelfSystemExemptAndBlankPackages() {
        val engine = BlockingDecisionEngine(selfPackageName = selfPkg)
        val config = BlockerConfig(
            schedules = listOf(
                morningSchedule.copy(
                    blockedPackages = setOf(selfPkg, "com.android.systemui", "com.example.instagram"),
                ),
            ),
        )

        assertEquals(
            BlockDecision.Allowed(AllowReason.BLANK_PACKAGE),
            engine.evaluate(null, null, config, now),
        )
        assertEquals(
            BlockDecision.Allowed(AllowReason.BLANK_PACKAGE),
            engine.evaluate("   ", null, config, now),
        )
        assertEquals(
            BlockDecision.Allowed(AllowReason.SELF_APP),
            engine.evaluate(selfPkg, null, config, now),
        )
        assertEquals(
            BlockDecision.Allowed(AllowReason.SYSTEM_EXEMPT),
            engine.evaluate(
                "com.android.systemui",
                null,
                config,
                now,
                systemExemptPackages = setOf("com.android.systemui"),
            ),
        )
    }

    @Test
    fun tamperPolicySeamRunsEvenWithoutActiveSchedulesAndControlsConfigMutation() {
        val engineWithTamper = BlockingDecisionEngine(
            selfPackageName = selfPkg,
            tamperPolicy = PasswordTamperPolicy(selfPackageName = selfPkg, selfAppName = "Focrypt"),
        )
        val hashed = PasscodeHasher.hash("1234")
        val configNoSchedules = BlockerConfig(
            schedules = listOf(eveningSchedule),
            tamperConfig = TamperConfig(
                enabled = true,
                passcodeHash = hashed.hashBase64,
                passcodeSalt = hashed.saltBase64,
            ),
        )

        val decision = engineWithTamper.evaluate(
            context = ForegroundContext(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity",
            ),
            config = configNoSchedules,
            now = now,
        )
        assertTrue(decision is BlockDecision.Blocked)
        val blocked = decision as BlockDecision.Blocked
        assertEquals(BlockSource.TAMPER_PROTECTION, blocked.source)
        assertEquals(TamperBlockReason.DEVELOPER_OPTIONS, blocked.tamperReason)
        assertFalse(engineWithTamper.canModifyConfiguration(configNoSchedules, now))

        val defaultEngine = BlockingDecisionEngine(selfPackageName = selfPkg)
        assertEquals(
            BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE),
            defaultEngine.evaluate("com.android.settings", null, configNoSchedules, now),
        )
        assertTrue(defaultEngine.canModifyConfiguration(configNoSchedules, now))
    }

    @Test
    fun perScheduleBreakUnblocksOnlyThatSchedulesAppsWithoutAffectingOtherSchedulesOrTamper() {
        val engine = BlockingDecisionEngine(
            selfPackageName = selfPkg,
            tamperPolicy = PasswordTamperPolicy(selfPackageName = selfPkg, selfAppName = "Focrypt"),
        )
        val morningWithBreaks = morningSchedule.copy(
            breakDurationMinutes = 10,
            breakIntervalMinutes = 30,
        )
        val strictGamesSchedule = BlockSchedule(
            id = "games",
            name = "Games",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("com.example.games"),
        )
        val nowMs = now.toInstant().toEpochMilli()
        val hashed = PasscodeHasher.hash("1234")
        val config = BlockerConfig(
            schedules = listOf(morningWithBreaks, strictGamesSchedule),
            tamperConfig = TamperConfig(
                enabled = true,
                passcodeHash = hashed.hashBase64,
                passcodeSalt = hashed.saltBase64,
            ),
            breakStates = mapOf(
                morningWithBreaks.id to ScheduleBreakState(
                    activeBreakUntilEpochMs = nowMs + 5 * 60_000L,
                    lastBreakEndedAtEpochMs = nowMs + 5 * 60_000L,
                ),
            ),
        )

        // Instagram (in Morning, which is on break) is allowed
        assertEquals(
            BlockDecision.Allowed(AllowReason.ON_BREAK),
            engine.evaluate("com.example.instagram", null, config, now),
        )

        // Games (in strictGamesSchedule, NOT on break) is STILL blocked!
        val gamesDecision = engine.evaluate("com.example.games", null, config, now)
        assertTrue(gamesDecision is BlockDecision.Blocked)
        assertEquals(listOf("games"), (gamesDecision as BlockDecision.Blocked).activeSchedules.map { it.id })

        // Tamper Protection is STILL enforced during break
        val tamperDecision = engine.evaluate(
            context = ForegroundContext(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity",
            ),
            config = config,
            now = now,
        )
        assertTrue(tamperDecision is BlockDecision.Blocked)
        assertEquals(BlockSource.TAMPER_PROTECTION, (tamperDecision as BlockDecision.Blocked).source)

        // Overlapping strict schedule blocking the SAME app still blocks and cites only the enforcing schedule
        val overlappingStrictIg = strictGamesSchedule.copy(
            id = "strict-ig",
            blockedPackages = setOf("com.example.instagram"),
        )
        val overlapConfig = config.copy(schedules = listOf(morningWithBreaks, overlappingStrictIg))
        val igOverlap = engine.evaluate("com.example.instagram", null, overlapConfig, now)
        assertTrue(igOverlap is BlockDecision.Blocked)
        assertEquals(listOf("strict-ig"), (igOverlap as BlockDecision.Blocked).activeSchedules.map { it.id })
    }
}
