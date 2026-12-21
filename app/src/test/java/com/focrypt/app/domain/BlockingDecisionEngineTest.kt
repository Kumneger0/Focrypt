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

    @Test
    fun evaluateVisibleWindowsDetectsBlockedAppInSplitScreenOrPopupWindow() {
        val engine = BlockingDecisionEngine(
            selfPackageName = selfPkg,
            tamperPolicy = PasswordTamperPolicy(selfPackageName = selfPkg, selfAppName = "Focrypt"),
        )
        val nowMs = now.toInstant().toEpochMilli()
        val morningWithBreaks = morningSchedule.copy(
            breakDurationMinutes = 10,
            breakIntervalMinutes = 30,
        )
        val youtubeStrict = BlockSchedule(
            id = "strict-yt",
            name = "YouTube Strict",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("com.example.youtube"),
        )
        val config = BlockerConfig(
            schedules = listOf(morningWithBreaks, youtubeStrict),
            breakStates = mapOf(
                morningWithBreaks.id to ScheduleBreakState(
                    activeBreakUntilEpochMs = nowMs + 5 * 60_000L,
                    lastBreakEndedAtEpochMs = nowMs + 5 * 60_000L,
                ),
            ),
        )

        // Primary window is allowed (Calculator or Instagram on break), secondary split window is blocked YouTube
        val splitBlocked = engine.evaluateVisibleWindows(
            primaryContext = ForegroundContext(packageName = "com.example.instagram"),
            visiblePackages = listOf("com.example.instagram", "com.example.youtube"),
            config = config,
            now = now,
        )
        assertTrue(splitBlocked is BlockDecision.Blocked)
        assertEquals("com.example.youtube", (splitBlocked as BlockDecision.Blocked).packageName)
        assertEquals(listOf("strict-yt"), splitBlocked.activeSchedules.map { it.id })

        // Secondary window allowed -> preserves primary Allowed decision
        val allAllowed = engine.evaluateVisibleWindows(
            primaryContext = ForegroundContext(packageName = "com.example.instagram"),
            visiblePackages = listOf("com.example.instagram", "com.android.calculator2"),
            config = config,
            now = now,
        )
        assertEquals(BlockDecision.Allowed(AllowReason.ON_BREAK), allAllowed)

        // Split-screen: focused benign app + unfocused Settings pane showing Focrypt Accessibility / Device Admin
        val hashed = PasscodeHasher.hash("1234")
        val tamperEngine = BlockingDecisionEngine(
            selfPackageName = selfPkg,
            tamperPolicy = PasswordTamperPolicy(selfPackageName = selfPkg, selfAppName = "Focrypt"),
        )
        val tamperConfig = BlockerConfig(
            tamperConfig = TamperConfig(
                enabled = true,
                passcodeHash = hashed.hashBase64,
                passcodeSalt = hashed.saltBase64,
            ),
        )
        val secondaryTamper = tamperEngine.evaluateVisibleWindows(
            primaryContext = ForegroundContext(packageName = "com.sec.android.app.calculator"),
            visiblePackages = listOf("com.sec.android.app.calculator", PasswordTamperPolicy.SETTINGS_PACKAGE),
            config = tamperConfig,
            now = now,
            secondaryContexts = listOf(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.homepage.SettingsHomepageActivity",
                    windowTitle = "Settings",
                    visibleTexts = listOf(
                        "Focrypt App Blocker",
                        "On",
                        "Focrypt App Blocker shortcut",
                    ),
                ),
            ),
        )
        assertTrue(secondaryTamper is BlockDecision.Blocked)
        assertEquals(BlockSource.TAMPER_PROTECTION, (secondaryTamper as BlockDecision.Blocked).source)
        assertEquals(TamperBlockReason.ACCESSIBILITY_SETTINGS, secondaryTamper.tamperReason)
    }

    @Test
    fun quickLockBlocksWhileActiveAllowsAfterExpiryAndOverridesScheduleBreaks() {
        val engine = BlockingDecisionEngine(selfPackageName = selfPkg)
        val nowMs = now.toInstant().toEpochMilli()
        val morningWithBreak = morningSchedule.copy(
            breakDurationMinutes = 10,
            breakIntervalMinutes = 30,
        )
        val quickLock = QuickLockSession(
            blockedPackages = setOf("com.example.instagram", "com.example.reddit"),
            endsAtEpochMs = nowMs + 60 * 60_000L,
        )
        val config = BlockerConfig(
            schedules = listOf(morningWithBreak),
            breakStates = mapOf(
                morningWithBreak.id to ScheduleBreakState(
                    activeBreakUntilEpochMs = nowMs + 10 * 60_000L,
                    lastBreakEndedAtEpochMs = nowMs + 10 * 60_000L,
                ),
            ),
            quickLock = quickLock,
        )

        // Reddit is blocked by Quick Lock even though no recurring schedule includes it
        val reddit = engine.evaluate("com.example.reddit", null, config, now)
        assertTrue(reddit is BlockDecision.Blocked)
        assertEquals(BlockSource.QUICK_LOCK, (reddit as BlockDecision.Blocked).source)
        assertEquals(quickLock.endsAtEpochMs, reddit.quickLockEndsAtEpochMs)

        // Instagram is STILL blocked by Quick Lock even though Morning schedule is on break
        val ig = engine.evaluate("com.example.instagram", null, config, now)
        assertTrue(ig is BlockDecision.Blocked)
        assertEquals(BlockSource.QUICK_LOCK, (ig as BlockDecision.Blocked).source)

        // After Quick Lock expires (exact boundary at 11:30 while Morning is still active), Reddit is allowed
        val afterExpiry = now.plusHours(1)
        assertEquals(
            BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
            engine.evaluate("com.example.reddit", null, config, afterExpiry),
        )
    }

    @Test
    fun blocksBrowserWebsitesInScheduleAndQuickLockAndRespectsBreaks() {
        val engine = BlockingDecisionEngine(selfPackageName = selfPkg)
        val nowMs = now.toInstant().toEpochMilli()
        val siteSchedule = morningSchedule.copy(
            blockedPackages = emptySet(),
            blockedWebsites = setOf("youtube.com", "reddit.com"),
            breakDurationMinutes = 5,
            breakIntervalMinutes = 30,
        )
        val config = BlockerConfig(schedules = listOf(siteSchedule))

        // Allowed URL in Chrome
        assertEquals(
            BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
            engine.evaluate(
                ForegroundContext(packageName = "com.android.chrome", currentUrl = "https://wikipedia.org"),
                config,
                now,
            ),
        )

        // Blocked URL in Chrome
        val blockedSite = engine.evaluate(
            ForegroundContext(packageName = "com.android.chrome", currentUrl = "https://m.youtube.com/watch?v=1"),
            config,
            now,
        )
        assertTrue(blockedSite is BlockDecision.Blocked)
        assertEquals(BlockSource.USER_SCHEDULE, (blockedSite as BlockDecision.Blocked).source)
        assertEquals("youtube.com", blockedSite.blockedWebsite)

        // On break -> allowed
        val onBreakConfig = config.copy(
            breakStates = mapOf(
                siteSchedule.id to ScheduleBreakState(
                    activeBreakUntilEpochMs = nowMs + 5 * 60_000L,
                    lastBreakEndedAtEpochMs = nowMs + 5 * 60_000L,
                ),
            ),
        )
        assertEquals(
            BlockDecision.Allowed(AllowReason.ON_BREAK),
            engine.evaluate(
                ForegroundContext(packageName = "com.android.chrome", currentUrl = "https://youtube.com"),
                onBreakConfig,
                now,
            ),
        )

        // Quick Lock website blocks even during schedule break
        val qlConfig = onBreakConfig.copy(
            quickLock = QuickLockSession(
                blockedWebsites = setOf("youtube.com"),
                endsAtEpochMs = nowMs + 30 * 60_000L,
            ),
        )
        val qlBlocked = engine.evaluate(
            ForegroundContext(packageName = "com.android.chrome", currentUrl = "https://youtube.com"),
            qlConfig,
            now,
        )
        assertTrue(qlBlocked is BlockDecision.Blocked)
        assertEquals(BlockSource.QUICK_LOCK, (qlBlocked as BlockDecision.Blocked).source)
        assertEquals("youtube.com", qlBlocked.blockedWebsite)
    }

    @Test
    fun blocksAppWhenDailyUsageLimitIsReached() {
        val engine = BlockingDecisionEngine(selfPackageName = selfPkg)
        val rule = UsageLimitRule(
            id = "yt-cap",
            name = "YouTube Cap",
            enabled = true,
            targetPackages = setOf("com.example.youtube"),
            dailyTimeLimitMinutes = 20,
        )
        val config = BlockerConfig(usageLimits = listOf(rule))

        val allowed = engine.evaluate(
            context = ForegroundContext(packageName = "com.example.youtube"),
            config = config,
            now = now,
            usageByPackage = mapOf("com.example.youtube" to PackageUsageToday(foregroundMs = 10 * 60_000L, launchCount = 1)),
        )
        assertEquals(BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE), allowed)

        val blocked = engine.evaluate(
            context = ForegroundContext(packageName = "com.example.youtube"),
            config = config,
            now = now,
            usageByPackage = mapOf("com.example.youtube" to PackageUsageToday(foregroundMs = 20 * 60_000L, launchCount = 2)),
        )
        assertTrue(blocked is BlockDecision.Blocked)
        assertEquals(BlockSource.USAGE_LIMIT, (blocked as BlockDecision.Blocked).source)
        assertEquals(listOf("yt-cap"), blocked.exceededUsageRules.map { it.id })
    }

    @Test
    fun appStoresBlockedOnlyDuringActiveScheduleOrExceededUsageLimit() {
        val engine = BlockingDecisionEngine(
            selfPackageName = selfPkg,
            tamperPolicy = PasswordTamperPolicy(selfPackageName = selfPkg, selfAppName = "Focrypt"),
        )
        val hashed = PasscodeHasher.hash("1234")
        val tamper = TamperConfig(
            enabled = true,
            passcodeHash = hashed.hashBase64,
            passcodeSalt = hashed.saltBase64,
            blockAppStores = true,
        )
        val playStore = ForegroundContext(packageName = "com.android.vending")

        // No active schedule or exceeded limit -> Play Store is allowed
        val freeTimeConfig = BlockerConfig(tamperConfig = tamper)
        assertEquals(
            BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE),
            engine.evaluate(playStore, freeTimeConfig, now),
        )

        // Active schedule -> Play Store is blocked by Tamper Protection
        val activeConfig = BlockerConfig(
            schedules = listOf(morningSchedule),
            tamperConfig = tamper,
        )
        val duringSchedule = engine.evaluate(playStore, activeConfig, now)
        assertTrue(duringSchedule is BlockDecision.Blocked)
        assertEquals(BlockSource.TAMPER_PROTECTION, (duringSchedule as BlockDecision.Blocked).source)
        assertEquals(TamperBlockReason.APP_STORES, duringSchedule.tamperReason)

        // Exceeded daily usage limit -> Play Store is blocked by Tamper Protection
        val limitConfig = BlockerConfig(
            usageLimits = listOf(
                UsageLimitRule(
                    id = "yt-cap",
                    name = "YouTube Cap",
                    enabled = true,
                    targetPackages = setOf("com.example.youtube"),
                    dailyTimeLimitMinutes = 20,
                ),
            ),
            tamperConfig = tamper,
        )
        val duringUsageLimit = engine.evaluate(
            context = playStore,
            config = limitConfig,
            now = now,
            usageByPackage = mapOf("com.example.youtube" to PackageUsageToday(foregroundMs = 20 * 60_000L, launchCount = 1)),
        )
        assertTrue(duringUsageLimit is BlockDecision.Blocked)
        assertEquals(BlockSource.TAMPER_PROTECTION, (duringUsageLimit as BlockDecision.Blocked).source)
        assertEquals(TamperBlockReason.APP_STORES, duringUsageLimit.tamperReason)
    }

    @Test
    fun allowlistHonorsEssentialAppsAndNeverBlocksNonLauncherSystemPackages() {
        val engine = BlockingDecisionEngine(selfPackageName = selfPkg)
        val essential = setOf(
            "com.google.android.apps.messaging",
            "com.google.android.contacts",
            "com.google.android.deskclock",
            "com.android.settings",
        )
        val launchable = essential + setOf("org.telegram.messenger", "com.google.android.youtube")
        val isLaunchable: (String) -> Boolean = { it in launchable }

        val allowTelegramSchedule = morningSchedule.copy(
            blockMode = BlockMode.ALLOWLIST,
            blockedPackages = setOf("org.telegram.messenger"),
            allowEssentialApps = true,
        )
        val defaultConfig = BlockerConfig(schedules = listOf(allowTelegramSchedule))

        // Allowed app (Telegram) passes
        assertEquals(
            BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
            engine.evaluate(
                ForegroundContext(packageName = "org.telegram.messenger"),
                defaultConfig,
                now,
                essentialPackages = essential,
                isLaunchablePackage = isLaunchable,
            ),
        )
        // Essential apps pass when allowEssentialApps = true
        for (pkg in essential) {
            assertEquals(
                BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
                engine.evaluate(
                    ForegroundContext(packageName = pkg),
                    defaultConfig,
                    now,
                    essentialPackages = essential,
                    isLaunchablePackage = isLaunchable,
                ),
            )
        }
        // Hidden / non-launcher OS helper packages (permission controller, call UI, share sheet) pass
        assertEquals(
            BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
            engine.evaluate(
                ForegroundContext(packageName = "com.android.permissioncontroller"),
                defaultConfig,
                now,
                essentialPackages = essential,
                isLaunchablePackage = isLaunchable,
            ),
        )
        // Distracting launchable app is blocked
        val ytBlocked = engine.evaluate(
            ForegroundContext(packageName = "com.google.android.youtube"),
            defaultConfig,
            now,
            essentialPackages = essential,
            isLaunchablePackage = isLaunchable,
        )
        assertTrue(ytBlocked is BlockDecision.Blocked)
        assertEquals(BlockSource.USER_SCHEDULE, (ytBlocked as BlockDecision.Blocked).source)

        // When allowEssentialApps = false, essential launchable apps (SMS/Clock) ARE blocked,
        // while non-launcher OS helpers STILL pass
        val strictSchedule = allowTelegramSchedule.copy(allowEssentialApps = false)
        val strictConfig = BlockerConfig(schedules = listOf(strictSchedule))
        assertTrue(
            engine.evaluate(
                ForegroundContext(packageName = "com.google.android.apps.messaging"),
                strictConfig,
                now,
                essentialPackages = essential,
                isLaunchablePackage = isLaunchable,
            ) is BlockDecision.Blocked,
        )
        assertEquals(
            BlockDecision.Allowed(AllowReason.NOT_BLOCKED),
            engine.evaluate(
                ForegroundContext(packageName = "com.samsung.android.app.telephonyui"),
                strictConfig,
                now,
                essentialPackages = essential,
                isLaunchablePackage = isLaunchable,
            ),
        )

        // Quick Lock Allowlist honors allowEssentialApps and non-launcher packages the same way
        val nowMs = now.toInstant().toEpochMilli()
        val qlDefault = BlockerConfig(
            quickLock = QuickLockSession(
                blockedPackages = setOf("org.telegram.messenger"),
                blockMode = BlockMode.ALLOWLIST,
                allowEssentialApps = true,
                endsAtEpochMs = nowMs + 60_000L,
            ),
        )
        assertEquals(
            BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE),
            engine.evaluate(
                ForegroundContext(packageName = "com.google.android.apps.messaging"),
                qlDefault,
                now,
                essentialPackages = essential,
                isLaunchablePackage = isLaunchable,
            ),
        )
        assertEquals(
            BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE),
            engine.evaluate(
                ForegroundContext(packageName = "com.android.permissioncontroller"),
                qlDefault,
                now,
                essentialPackages = essential,
                isLaunchablePackage = isLaunchable,
            ),
        )
        assertTrue(
            engine.evaluate(
                ForegroundContext(packageName = "com.google.android.youtube"),
                qlDefault,
                now,
                essentialPackages = essential,
                isLaunchablePackage = isLaunchable,
            ) is BlockDecision.Blocked,
        )
    }
}
