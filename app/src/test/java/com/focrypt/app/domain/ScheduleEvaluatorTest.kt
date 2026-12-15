package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleEvaluatorTest {

    private val evaluator = ScheduleEvaluator()
    private val utc: ZoneId = ZoneId.of("UTC")

    @Test
    fun sameDayScheduleRespectsHalfOpenBoundaries() {
        val schedule = BlockSchedule(
            id = "work",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
        )

        // Monday 2026-12-14
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 14, 8, 59)))
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 14, 9, 0)))
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 14, 13, 30)))
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 14, 16, 59)))
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 14, 17, 0)))
        // Tuesday not selected
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 15, 10, 0)))
    }

    @Test
    fun overnightScheduleSpansMidnightOntoNextDay() {
        val schedule = BlockSchedule(
            id = "sleep",
            name = "Sleep",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.FRIDAY),
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 7 * 60,
        )

        // Thursday 2026-12-17 23:00 -> inactive
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 17, 23, 0)))
        // Friday 2026-12-18
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 18, 21, 59)))
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 18, 22, 0)))
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 18, 23, 59)))
        // Saturday 2026-12-19 morning spillover
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 19, 0, 0)))
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 19, 6, 59)))
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 19, 7, 0)))
        // Saturday night 22:00 -> inactive because Saturday not selected
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 19, 22, 0)))
    }

    @Test
    fun overnightEndingAtMidnightStopsAtZeroZero() {
        val schedule = BlockSchedule(
            id = "evening",
            name = "Evening",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.WEDNESDAY),
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 0,
        )

        // Wednesday 2026-12-16
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 16, 22, 0)))
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 16, 23, 59)))
        // Thursday 2026-12-17 00:00 -> inactive
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 17, 0, 0)))
    }

    @Test
    fun sundayToMondayOvernightRolloverWorksAcrossWeekBoundary() {
        val schedule = BlockSchedule(
            id = "sun-night",
            name = "Sunday Night",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.SUNDAY),
            startMinuteOfDay = 23 * 60,
            endMinuteOfDay = 6 * 60,
        )

        // Sunday 2026-12-13 23:30
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 13, 23, 30)))
        // Monday 2026-12-14 05:59
        assertTrue(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 14, 5, 59)))
        // Monday 2026-12-14 06:00
        assertFalse(evaluator.isScheduleActive(schedule, atUtc(2026, 12, 14, 6, 0)))
    }

    @Test
    fun allDayAndShiftedTwentyFourHourSchedules() {
        val midnightAllDay = BlockSchedule(
            id = "all-day",
            name = "All Day",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 0,
            endMinuteOfDay = 0,
        )
        // Tuesday 2026-12-15
        assertTrue(evaluator.isScheduleActive(midnightAllDay, atUtc(2026, 12, 15, 0, 0)))
        assertTrue(evaluator.isScheduleActive(midnightAllDay, atUtc(2026, 12, 15, 23, 59)))
        assertFalse(evaluator.isScheduleActive(midnightAllDay, atUtc(2026, 12, 16, 0, 0)))

        val shifted24h = BlockSchedule(
            id = "shifted-24h",
            name = "24h from 09:00",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 9 * 60,
        )
        assertFalse(evaluator.isScheduleActive(shifted24h, atUtc(2026, 12, 15, 8, 59)))
        assertTrue(evaluator.isScheduleActive(shifted24h, atUtc(2026, 12, 15, 9, 0)))
        assertTrue(evaluator.isScheduleActive(shifted24h, atUtc(2026, 12, 16, 8, 59)))
        assertFalse(evaluator.isScheduleActive(shifted24h, atUtc(2026, 12, 16, 9, 0)))
    }

    @Test
    fun overlappingDisabledAndEmptyDaySchedulesAreHandledCorrectly() {
        val activeOne = BlockSchedule(
            id = "s1",
            name = "Focus 1",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 8 * 60,
            endMinuteOfDay = 12 * 60,
        )
        val activeTwo = BlockSchedule(
            id = "s2",
            name = "Focus 2",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 10 * 60,
            endMinuteOfDay = 14 * 60,
        )
        val disabled = BlockSchedule(
            id = "s3",
            name = "Disabled",
            enabled = false,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 0,
            endMinuteOfDay = 23 * 60,
        )
        val noDays = BlockSchedule(
            id = "s4",
            name = "Empty Days",
            enabled = true,
            daysOfWeek = emptySet(),
            startMinuteOfDay = 0,
            endMinuteOfDay = 23 * 60,
        )

        val now = atUtc(2026, 12, 15, 10, 30)
        val active = evaluator.activeSchedules(listOf(activeOne, activeTwo, disabled, noDays), now)
        assertEquals(listOf("s1", "s2"), active.map { it.id })
        assertTrue(evaluator.isAnyScheduleActive(listOf(disabled, activeTwo), now))
        assertFalse(evaluator.isAnyScheduleActive(listOf(disabled, noDays), now))
    }

    @Test
    fun timezoneChangesEvaluateWallClockInTargetZone() {
        // Tuesday 09:00-17:00 local time
        val schedule = BlockSchedule(
            id = "tz",
            name = "Local Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
        )

        // Instant: 2026-12-15T15:00:00Z
        val instant = Instant.parse("2026-12-15T15:00:00Z")
        // In UTC: Tue 15:00 -> active
        assertTrue(evaluator.isScheduleActive(schedule, instant.atZone(ZoneId.of("UTC"))))
        // In America/New_York (UTC-5): Tue 10:00 -> active
        assertTrue(evaluator.isScheduleActive(schedule, instant.atZone(ZoneId.of("America/New_York"))))
        // In Asia/Tokyo (UTC+9): Wed 00:00 -> inactive
        assertFalse(evaluator.isScheduleActive(schedule, instant.atZone(ZoneId.of("Asia/Tokyo"))))
    }

    @Test
    fun daylightSavingTransitionsFollowLocalWallClock() {
        val ny = ZoneId.of("America/New_York")
        val schedule = BlockSchedule(
            id = "dst",
            name = "DST Morning",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.SUNDAY),
            startMinuteOfDay = 1 * 60,
            endMinuteOfDay = 4 * 60,
        )

        // Spring-forward: 2026-03-08 01:59 EST -> 03:00 EDT
        val beforeGap = ZonedDateTime.of(2026, 3, 8, 1, 59, 0, 0, ny)
        val afterGap = beforeGap.plusMinutes(1) // 03:00 EDT
        assertEquals(3, afterGap.hour)
        assertTrue(evaluator.isScheduleActive(schedule, beforeGap))
        assertTrue(evaluator.isScheduleActive(schedule, afterGap))
        assertFalse(evaluator.isScheduleActive(schedule, afterGap.plusHours(1))) // 04:00 EDT

        // Fall-back: 2026-11-01 01:30 EDT and 01:30 EST are both in [01:00, 04:00)
        val firstOneThirty = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, ny)
        val secondOneThirty = firstOneThirty.plusHours(1)
        assertEquals(1, secondOneThirty.hour)
        assertTrue(evaluator.isScheduleActive(schedule, firstOneThirty))
        assertTrue(evaluator.isScheduleActive(schedule, secondOneThirty))
    }

    @Test
    fun nextBoundaryInstantFindsEarliestUpcomingStartAcrossSchedulesAndDays() {
        val disabled = BlockSchedule(
            id = "disabled",
            name = "Disabled",
            enabled = false,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("com.example.a"),
        )
        val noApps = BlockSchedule(
            id = "no-apps",
            name = "Empty",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = emptySet(),
        )
        val evening = BlockSchedule(
            id = "evening",
            name = "Evening",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            startMinuteOfDay = 20 * 60,
            endMinuteOfDay = 22 * 60,
            blockedPackages = setOf("com.example.yt"),
        )
        val morning = BlockSchedule(
            id = "morning",
            name = "Morning",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.WEDNESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("com.example.ig"),
        )

        val tuesdayMorning = atUtc(2026, 12, 15, 10, 0) // Tuesday 10:00
        assertEquals(
            atUtc(2026, 12, 15, 20, 0),
            evaluator.nextBoundaryInstant(listOf(disabled, noApps, evening, morning), tuesdayMorning),
        )

        // Exactly at 20:00 -> next boundary is strictly future (Wednesday 09:00)
        val atEightPm = atUtc(2026, 12, 15, 20, 0)
        assertEquals(
            atUtc(2026, 12, 16, 9, 0),
            evaluator.nextBoundaryInstant(listOf(disabled, noApps, evening, morning), atEightPm),
        )

        // Next week rollover when today's single weekly day already passed
        val onlyMonday = BlockSchedule(
            id = "monday-only",
            name = "Monday",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 8 * 60,
            endMinuteOfDay = 10 * 60,
            blockedPackages = setOf("com.example.ig"),
        )
        assertEquals(
            atUtc(2026, 12, 21, 8, 0),
            evaluator.nextBoundaryInstant(listOf(onlyMonday), atUtc(2026, 12, 14, 9, 0)),
        )
    }

    @Test
    fun nextStartInstantFindsUpcomingStartOrNullWhenDisabledOrEmpty() {
        val disabled = BlockSchedule(
            id = "disabled",
            name = "Disabled",
            enabled = false,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
        )
        assertNull(evaluator.nextStartInstant(disabled, atUtc(2026, 12, 15, 8, 0)))

        val noDays = disabled.copy(enabled = true, daysOfWeek = emptySet())
        assertNull(evaluator.nextStartInstant(noDays, atUtc(2026, 12, 15, 8, 0)))

        val schedule = BlockSchedule(
            id = "s1",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
        )
        // Before Tuesday 09:00 -> Tuesday 09:00
        assertEquals(
            atUtc(2026, 12, 15, 9, 0),
            evaluator.nextStartInstant(schedule, atUtc(2026, 12, 15, 8, 30)),
        )
        // At or after Tuesday 09:00 -> Thursday 09:00
        assertEquals(
            atUtc(2026, 12, 17, 9, 0),
            evaluator.nextStartInstant(schedule, atUtc(2026, 12, 15, 9, 0)),
        )

        val overnight = BlockSchedule(
            id = "night",
            name = "Night",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 6 * 60,
        )
        // Tuesday 21:40 -> Tuesday 22:00
        assertEquals(
            atUtc(2026, 12, 15, 22, 0),
            evaluator.nextStartInstant(overnight, atUtc(2026, 12, 15, 21, 40)),
        )
        // Tuesday 22:30 -> next Tuesday 22:00
        assertEquals(
            atUtc(2026, 12, 22, 22, 0),
            evaluator.nextStartInstant(overnight, atUtc(2026, 12, 15, 22, 30)),
        )
    }

    @Test
    fun nextTransitionInstantTracksScheduleEndsAndQuickLockExpiry() {
        val work = BlockSchedule(
            id = "work",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            blockedPackages = setOf("com.a"),
        )
        val activeNow = atUtc(2026, 12, 15, 10, 0) // Tuesday 10:00
        // Next transition is Tuesday 12:00 (end of active schedule)
        assertEquals(
            atUtc(2026, 12, 15, 12, 0),
            evaluator.nextTransitionInstant(listOf(work), null, activeNow),
        )

        val qlEnds = activeNow.plusMinutes(30)
        val ql = QuickLockSession(
            blockedPackages = setOf("com.b"),
            endsAtEpochMs = qlEnds.toInstant().toEpochMilli(),
        )
        assertEquals(
            qlEnds,
            evaluator.nextTransitionInstant(listOf(work), ql, activeNow),
        )

        val breakEnds = activeNow.plusMinutes(10)
        val breakStates = mapOf(
            "work" to ScheduleBreakState(
                activeBreakUntilEpochMs = breakEnds.toInstant().toEpochMilli(),
                lastBreakEndedAtEpochMs = breakEnds.toInstant().toEpochMilli(),
            ),
        )
        assertEquals(
            breakEnds,
            evaluator.nextTransitionInstant(listOf(work), ql, activeNow, breakStates),
        )
    }

    private fun atUtc(year: Int, month: Int, day: Int, hour: Int, minute: Int): ZonedDateTime {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, utc)
    }
}
