package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTighteningCheckerTest {

    private val utc: ZoneId = ZoneId.of("UTC")

    private val base = BlockSchedule(
        id = "work",
        name = "Work",
        enabled = true,
        daysOfWeek = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
        startMinuteOfDay = 9 * 60,
        endMinuteOfDay = 17 * 60,
        blockedPackages = setOf("com.example.ig"),
        breakDurationMinutes = 10,
        breakIntervalMinutes = 60,
    )

    private val lockedConfig = BlockerConfig(
        schedules = listOf(base),
        tamperConfig = TamperConfig(
            enabled = true,
            passcodeHash = "h",
            passcodeSalt = "s",
        ),
    )

    private val unlockedConfig = BlockerConfig(
        schedules = listOf(base),
        tamperConfig = TamperConfig(enabled = false),
    )

    @Test
    fun permitsAddingAppsDaysExpandingHoursAndTighteningOrRemovingBreaks() {
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(blockedPackages = base.blockedPackages + "com.example.yt"),
            ),
        )
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(daysOfWeek = base.daysOfWeek + DayOfWeek.WEDNESDAY),
            ),
        )
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(startMinuteOfDay = 8 * 60, endMinuteOfDay = 18 * 60),
            ),
        )
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(startMinuteOfDay = 0, endMinuteOfDay = 0),
            ),
        )
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(breakDurationMinutes = 5, breakIntervalMinutes = 90),
            ),
        )
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(breakDurationMinutes = 0, breakIntervalMinutes = 0),
            ),
        )
    }

    @Test
    fun rejectsDisablingRemovingAppsDaysShrinkingHoursOrLooseningBreaks() {
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(enabled = false),
            ),
        )
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(blockedPackages = emptySet()),
            ),
        )
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(daysOfWeek = setOf(DayOfWeek.MONDAY)),
            ),
        )
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(startMinuteOfDay = 10 * 60),
            ),
        )
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(endMinuteOfDay = 16 * 60),
            ),
        )
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(breakDurationMinutes = 15),
            ),
        )
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(breakIntervalMinutes = 30),
            ),
        )
        val strict = base.copy(breakDurationMinutes = 0, breakIntervalMinutes = 0)
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                strict,
                strict.copy(breakDurationMinutes = 5, breakIntervalMinutes = 60),
            ),
        )
    }

    @Test
    fun blockModeTransitionsAndOvernightWindowsCheckStrictnessCorrectly() {
        val allowlist = base.copy(
            blockMode = BlockMode.ALLOWLIST,
            blockedPackages = setOf("com.example.phone"),
        )
        // ALLOWLIST -> BLOCKLIST could unblock previously blocked apps -> rejected
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                allowlist,
                allowlist.copy(blockMode = BlockMode.BLOCKLIST, blockedPackages = setOf("com.example.ig")),
            ),
        )
        // BLOCKLIST -> ALLOWLIST with previously blocked app still allowed -> rejected
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(blockMode = BlockMode.ALLOWLIST, blockedPackages = setOf("com.example.ig")),
            ),
        )
        // BLOCKLIST -> ALLOWLIST with no previously blocked app allowed -> accepted
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                base,
                base.copy(blockMode = BlockMode.ALLOWLIST, blockedPackages = setOf("com.example.phone")),
            ),
        )

        val overnight = base.copy(
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 6 * 60,
        )
        // Expanding overnight earlier start and later end -> accepted
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                overnight,
                overnight.copy(startMinuteOfDay = 21 * 60, endMinuteOfDay = 7 * 60),
            ),
        )
        // Shrinking overnight -> rejected
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                overnight,
                overnight.copy(startMinuteOfDay = 23 * 60),
            ),
        )
        // Overnight -> All Day without next day selected drops spillover -> rejected
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                overnight,
                overnight.copy(startMinuteOfDay = 0, endMinuteOfDay = 0),
            ),
        )
        // Overnight -> All Day with next day selected -> accepted
        assertTrue(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                overnight,
                overnight.copy(
                    daysOfWeek = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                    startMinuteOfDay = 0,
                    endMinuteOfDay = 0,
                ),
            ),
        )
    }

    @Test
    fun evaluateLockStateDetectsActiveAndSubThirtyMinutePreStartWindow() {
        // Active at Monday 10:00
        assertEquals(
            ScheduleLockState.Active,
            ScheduleTighteningChecker.evaluateLockState(base, atUtc(2026, 12, 14, 10, 0)),
        )
        // 15 minutes before Monday 09:00 -> StartingSoon(15m)
        assertEquals(
            ScheduleLockState.StartingSoon(15L * 60_000L),
            ScheduleTighteningChecker.evaluateLockState(base, atUtc(2026, 12, 14, 8, 45)),
        )
        // 29m59s before start -> StartingSoon
        assertEquals(
            ScheduleLockState.StartingSoon(29L * 60_000L + 59_000L),
            ScheduleTighteningChecker.evaluateLockState(
                base,
                ZonedDateTime.of(2026, 12, 14, 8, 30, 1, 0, utc),
            ),
        )
        // 1 second before start -> StartingSoon
        assertEquals(
            ScheduleLockState.StartingSoon(1_000L),
            ScheduleTighteningChecker.evaluateLockState(
                base,
                ZonedDateTime.of(2026, 12, 14, 8, 59, 59, 0, utc),
            ),
        )
        // Exactly 30m00s before start -> Unlocked (< 30 min only)
        assertEquals(
            ScheduleLockState.Unlocked,
            ScheduleTighteningChecker.evaluateLockState(base, atUtc(2026, 12, 14, 8, 30)),
        )
        // 45 min before start -> Unlocked
        assertEquals(
            ScheduleLockState.Unlocked,
            ScheduleTighteningChecker.evaluateLockState(base, atUtc(2026, 12, 14, 8, 15)),
        )
        // Disabled schedule -> Unlocked even during window
        assertEquals(
            ScheduleLockState.Unlocked,
            ScheduleTighteningChecker.evaluateLockState(base.copy(enabled = false), atUtc(2026, 12, 14, 10, 0)),
        )

        // Overnight spillover active Tuesday 05:00 & pre-start Monday 21:40
        val overnight = base.copy(
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 6 * 60,
        )
        assertEquals(
            ScheduleLockState.StartingSoon(20L * 60_000L),
            ScheduleTighteningChecker.evaluateLockState(overnight, atUtc(2026, 12, 14, 21, 40)),
        )
        assertEquals(
            ScheduleLockState.Active,
            ScheduleTighteningChecker.evaluateLockState(overnight, atUtc(2026, 12, 15, 5, 0)),
        )
    }

    @Test
    fun evaluateTogglePolicyAllowsEnableBlocksLockWindowEvenWithoutTamper() {
        val mondayUnlocked = atUtc(2026, 12, 14, 8, 0)
        val mondaySoon = atUtc(2026, 12, 14, 8, 45)
        val mondayActive = atUtc(2026, 12, 14, 10, 0)

        // Enabling a disabled schedule is always allowed without passcode
        val disabled = base.copy(enabled = false)
        assertEquals(
            ScheduleChangePolicy.Allowed,
            ScheduleTighteningChecker.evaluateTogglePolicy(lockedConfig, disabled, true, mondayActive),
        )

        // Disabling while active or <30 min is blocked even when tamper protection is OFF
        assertTrue(
            ScheduleTighteningChecker.evaluateTogglePolicy(unlockedConfig, base, false, mondayActive)
                is ScheduleChangePolicy.BlockedByScheduleLock,
        )
        assertTrue(
            ScheduleTighteningChecker.evaluateTogglePolicy(unlockedConfig, base, false, mondaySoon)
                is ScheduleChangePolicy.BlockedByScheduleLock,
        )
        assertTrue(
            ScheduleTighteningChecker.evaluateTogglePolicy(lockedConfig, base, false, mondayActive)
                is ScheduleChangePolicy.BlockedByScheduleLock,
        )

        // Outside lock window: tamper ON requires passcode, tamper OFF is allowed
        assertEquals(
            ScheduleChangePolicy.RequiresPasscode,
            ScheduleTighteningChecker.evaluateTogglePolicy(lockedConfig, base, false, mondayUnlocked),
        )
        assertEquals(
            ScheduleChangePolicy.Allowed,
            ScheduleTighteningChecker.evaluateTogglePolicy(unlockedConfig, base, false, mondayUnlocked),
        )
    }

    @Test
    fun evaluateEditAndDeletePoliciesEnforceTighteningAlwaysAndHardLockWhenActiveOrSoon() {
        val mondayUnlocked = atUtc(2026, 12, 14, 8, 0)
        val mondaySoon = atUtc(2026, 12, 14, 8, 45)
        val mondayActive = atUtc(2026, 12, 14, 10, 0)

        val tightened = base.copy(blockedPackages = base.blockedPackages + "com.example.yt")
        val weakened = base.copy(blockedPackages = emptySet())

        // Tightening is always allowed (even active, <30 min, tamper ON)
        assertEquals(
            ScheduleChangePolicy.Allowed,
            ScheduleTighteningChecker.evaluateEditPolicy(lockedConfig, base, tightened, mondayActive),
        )
        assertEquals(
            ScheduleChangePolicy.Allowed,
            ScheduleTighteningChecker.evaluateEditPolicy(lockedConfig, base, tightened, mondaySoon),
        )

        // Weakening while active or <30 min is hard-blocked even when tamper OFF
        assertTrue(
            ScheduleTighteningChecker.evaluateEditPolicy(unlockedConfig, base, weakened, mondayActive)
                is ScheduleChangePolicy.BlockedByScheduleLock,
        )
        assertTrue(
            ScheduleTighteningChecker.evaluateEditPolicy(unlockedConfig, base, weakened, mondaySoon)
                is ScheduleChangePolicy.BlockedByScheduleLock,
        )

        // Weakening outside lock window: tamper ON requires passcode, tamper OFF is allowed
        assertEquals(
            ScheduleChangePolicy.RequiresPasscode,
            ScheduleTighteningChecker.evaluateEditPolicy(lockedConfig, base, weakened, mondayUnlocked),
        )
        assertEquals(
            ScheduleChangePolicy.Allowed,
            ScheduleTighteningChecker.evaluateEditPolicy(unlockedConfig, base, weakened, mondayUnlocked),
        )

        // Deleting while active or <30 min is hard-blocked even when tamper OFF
        assertTrue(
            ScheduleTighteningChecker.evaluateDeletePolicy(unlockedConfig, base, mondayActive)
                is ScheduleChangePolicy.BlockedByScheduleLock,
        )
        assertTrue(
            ScheduleTighteningChecker.evaluateDeletePolicy(unlockedConfig, base, mondaySoon)
                is ScheduleChangePolicy.BlockedByScheduleLock,
        )
        assertEquals(
            ScheduleChangePolicy.RequiresPasscode,
            ScheduleTighteningChecker.evaluateDeletePolicy(lockedConfig, base, mondayUnlocked),
        )
        assertEquals(
            ScheduleChangePolicy.Allowed,
            ScheduleTighteningChecker.evaluateDeletePolicy(unlockedConfig, base, mondayUnlocked),
        )
    }

    @Test
    fun findBlockingLockForRestoreProtectsActiveAndStartingSoonSchedules() {
        val activeTime = atUtc(2026, 12, 14, 10, 0)
        val soonTime = atUtc(2026, 12, 14, 8, 45)
        val unlockedTime = atUtc(2026, 12, 14, 8, 0)

        // Deleting a locked schedule via restore -> blocked
        val blockedDelete = ScheduleTighteningChecker.findBlockingLockForRestore(
            currentSchedules = listOf(base),
            replacementSchedules = emptyList(),
            now = activeTime,
        )
        assertEquals(ScheduleLockState.Active, blockedDelete?.second)

        // Weakening a starting-soon schedule via restore -> blocked
        val blockedWeaken = ScheduleTighteningChecker.findBlockingLockForRestore(
            currentSchedules = listOf(base),
            replacementSchedules = listOf(base.copy(blockedPackages = emptySet())),
            now = soonTime,
        )
        assertTrue(blockedWeaken?.second is ScheduleLockState.StartingSoon)

        // Keeping or tightening the locked schedule -> allowed
        assertNull(
            ScheduleTighteningChecker.findBlockingLockForRestore(
                currentSchedules = listOf(base),
                replacementSchedules = listOf(base.copy(blockedPackages = base.blockedPackages + "com.example.yt")),
                now = activeTime,
            ),
        )

        // Replacing unlocked schedules -> allowed
        assertNull(
            ScheduleTighteningChecker.findBlockingLockForRestore(
                currentSchedules = listOf(base),
                replacementSchedules = emptyList(),
                now = unlockedTime,
            ),
        )
    }

    private fun atUtc(year: Int, month: Int, day: Int, hour: Int, minute: Int): ZonedDateTime {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, utc)
    }
}
