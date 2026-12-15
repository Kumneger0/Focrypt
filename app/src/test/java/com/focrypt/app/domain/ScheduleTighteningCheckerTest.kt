package com.focrypt.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class ScheduleTighteningCheckerTest {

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
        // Longer break or shorter interval loosens the rule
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
        // Adding breaks to a strict schedule loosens it
        val strict = base.copy(breakDurationMinutes = 0, breakIntervalMinutes = 0)
        assertFalse(
            ScheduleTighteningChecker.isStrictTighteningEdit(
                strict,
                strict.copy(breakDurationMinutes = 5, breakIntervalMinutes = 60),
            ),
        )
    }

    @Test
    fun topLevelAddAndToggleHelpersFollowTightenOnlyFlag() {
        val lockedStrict = BlockerConfig(
            tamperConfig = TamperConfig(
                enabled = true,
                passcodeHash = "h",
                passcodeSalt = "s",
                allowTightenWithoutPasscode = false,
            ),
        )
        assertFalse(ScheduleTighteningChecker.canAddScheduleWithoutPasscode(lockedStrict))
        assertFalse(ScheduleTighteningChecker.canToggleScheduleWithoutPasscode(lockedStrict, true))

        val lockedTightenOnly = BlockerConfig(
            tamperConfig = lockedStrict.tamperConfig.copy(allowTightenWithoutPasscode = true),
        )
        assertTrue(ScheduleTighteningChecker.canAddScheduleWithoutPasscode(lockedTightenOnly))
        assertTrue(ScheduleTighteningChecker.canToggleScheduleWithoutPasscode(lockedTightenOnly, true))
        assertFalse(ScheduleTighteningChecker.canToggleScheduleWithoutPasscode(lockedTightenOnly, false))
    }
}
