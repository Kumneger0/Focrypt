package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class BreakEvaluatorTest {

    private val evaluator = BreakEvaluator()
    private val utc = ZoneId.of("UTC")

    @Test
    fun scheduleWithoutBreaksAlwaysReturnsDisabled() {
        val schedule = BlockSchedule(
            id = "strict",
            name = "Strict",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
        )

        val status = evaluator.evaluateScheduleBreak(schedule, null, atUtc(2026, 12, 15, 11, 0))
        assertEquals(BreakStatus.Disabled, status)
    }

    @Test
    fun sameDayScheduleEnforcesInitialIntervalBreakAndNextCooldown() {
        val schedule = BlockSchedule(
            id = "work",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
            breakDurationMinutes = 10,
            breakIntervalMinutes = 60,
        )

        // 09:27 -> 33m remaining until first break at 10:00
        val early = evaluator.evaluateScheduleBreak(schedule, null, atUtc(2026, 12, 15, 9, 27))
        assertTrue(early is BreakStatus.Cooldown)
        assertEquals(33 * 60_000L, (early as BreakStatus.Cooldown).remainingMs)
        assertEquals("33m", formatMinutesCeil(early.remainingMs))

        // 10:00 -> exact boundary -> Available(10)
        val atTen = evaluator.evaluateScheduleBreak(schedule, null, atUtc(2026, 12, 15, 10, 0))
        assertEquals(BreakStatus.Available(10), atTen)

        // Take 10m break at 10:00 (active until 10:10)
        val tenMs = atUtc(2026, 12, 15, 10, 0).toInstant().toEpochMilli()
        val breakEndMs = tenMs + 10 * 60_000L
        val state = ScheduleBreakState(
            activeBreakUntilEpochMs = breakEndMs,
            lastBreakEndedAtEpochMs = breakEndMs,
        )

        // 10:05 -> OnBreak (5m remaining)
        val midBreak = evaluator.evaluateScheduleBreak(schedule, state, atUtc(2026, 12, 15, 10, 5))
        assertEquals(BreakStatus.OnBreak(breakEndMs, 5 * 60_000L), midBreak)

        // 10:10 -> Break expired -> Cooldown (60m until 11:10)
        val justEnded = evaluator.evaluateScheduleBreak(schedule, state, atUtc(2026, 12, 15, 10, 10))
        assertTrue(justEnded is BreakStatus.Cooldown)
        assertEquals(60 * 60_000L, (justEnded as BreakStatus.Cooldown).remainingMs)

        // 11:09 -> Cooldown (1m)
        val almostReady = evaluator.evaluateScheduleBreak(schedule, state, atUtc(2026, 12, 15, 11, 9))
        assertTrue(almostReady is BreakStatus.Cooldown)
        assertEquals(60_000L, (almostReady as BreakStatus.Cooldown).remainingMs)

        // 11:10 -> Available(10)
        val nextReady = evaluator.evaluateScheduleBreak(schedule, state, atUtc(2026, 12, 15, 11, 10))
        assertEquals(BreakStatus.Available(10), nextReady)
    }

    @Test
    fun overnightScheduleTracksWindowStartAcrossMidnightAndResetsNextOccurrence() {
        val schedule = BlockSchedule(
            id = "sleep",
            name = "Sleep",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.FRIDAY),
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 7 * 60,
            breakDurationMinutes = 10,
            breakIntervalMinutes = 60,
        )

        // Friday 22:30 -> 30m remaining until 23:00
        val friNight = evaluator.evaluateScheduleBreak(schedule, null, atUtc(2026, 12, 18, 22, 30))
        assertTrue(friNight is BreakStatus.Cooldown)
        assertEquals(30 * 60_000L, (friNight as BreakStatus.Cooldown).remainingMs)

        // Saturday 00:15 (same occurrence started Friday 22:00) -> Available(10)
        val satEarly = evaluator.evaluateScheduleBreak(schedule, null, atUtc(2026, 12, 19, 0, 15))
        assertEquals(BreakStatus.Available(10), satEarly)

        // Break taken 00:15..00:25 on Saturday
        val satBreakEndMs = atUtc(2026, 12, 19, 0, 25).toInstant().toEpochMilli()
        val state = ScheduleBreakState(
            activeBreakUntilEpochMs = satBreakEndMs,
            lastBreakEndedAtEpochMs = satBreakEndMs,
        )
        val satCooldown = evaluator.evaluateScheduleBreak(schedule, state, atUtc(2026, 12, 19, 0, 40))
        assertTrue(satCooldown is BreakStatus.Cooldown)
        assertEquals(45 * 60_000L, (satCooldown as BreakStatus.Cooldown).remainingMs)

        // Next week Friday 22:15 -> resets against new window start (Friday Dec 25 22:00) -> 45m remaining
        val nextWeek = evaluator.evaluateScheduleBreak(schedule, state, atUtc(2026, 12, 25, 22, 15))
        assertTrue(nextWeek is BreakStatus.Cooldown)
        assertEquals(45 * 60_000L, (nextWeek as BreakStatus.Cooldown).remainingMs)
    }

    @Test
    fun combinedBreakRespectsStrictOverlappingScheduleAndTakesConservativeLimits() {
        val withBreaksA = BlockSchedule(
            id = "a",
            name = "A",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
            breakDurationMinutes = 10,
            breakIntervalMinutes = 60,
        )
        val withBreaksB = BlockSchedule(
            id = "b",
            name = "B",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 10 * 60,
            endMinuteOfDay = 12 * 60,
            breakDurationMinutes = 5,
            breakIntervalMinutes = 30,
        )
        val strictNoBreaks = BlockSchedule(
            id = "strict",
            name = "Strict",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.TUESDAY),
            startMinuteOfDay = 10 * 60,
            endMinuteOfDay = 12 * 60,
        )

        // At 10:15 -> A is Available(10), strict has Disabled -> combined is Disabled
        val now = atUtc(2026, 12, 15, 10, 15)
        assertEquals(
            BreakStatus.Disabled,
            evaluator.evaluateCombinedBreak(listOf(withBreaksA, strictNoBreaks), emptyMap(), now),
        )

        // At 10:15 -> A is Available(10), B is Cooldown(15m remaining) -> combined is Cooldown(5, ..., 15m)
        val combinedCooldown = evaluator.evaluateCombinedBreak(listOf(withBreaksA, withBreaksB), emptyMap(), now)
        assertTrue(combinedCooldown is BreakStatus.Cooldown)
        assertEquals(5, (combinedCooldown as BreakStatus.Cooldown).durationMinutes)
        assertEquals(15 * 60_000L, combinedCooldown.remainingMs)

        // At 10:30 -> both Available -> combined is Available(min(10, 5) = 5)
        val combinedReady = evaluator.evaluateCombinedBreak(
            listOf(withBreaksA, withBreaksB),
            emptyMap(),
            atUtc(2026, 12, 15, 10, 30),
        )
        assertEquals(BreakStatus.Available(5), combinedReady)
    }

    @Test
    fun formatMinutesCeilFormatsSubMinuteMinutesAndHours() {
        assertEquals("0m", formatMinutesCeil(0L))
        assertEquals("< 1m", formatMinutesCeil(15_000L))
        assertEquals("33m", formatMinutesCeil(33 * 60_000L))
        assertEquals("1h", formatMinutesCeil(60 * 60_000L))
        assertEquals("1h 15m", formatMinutesCeil(75 * 60_000L))
    }

    @Test
    fun breakRuleEnforcesMaxOneThirdRatio() {
        assertEquals(0, BlockSchedule.maxBreakDurationForInterval(2))
        assertEquals(1, BlockSchedule.maxBreakDurationForInterval(3))
        assertEquals(1, BlockSchedule.maxBreakDurationForInterval(5))
        assertEquals(10, BlockSchedule.maxBreakDurationForInterval(30))
        assertEquals(20, BlockSchedule.maxBreakDurationForInterval(60))
        assertEquals(180, BlockSchedule.maxBreakDurationForInterval(540))
        assertEquals(180, BlockSchedule.maxBreakDurationForInterval(1440))

        // Valid boundaries
        val validCases = listOf(0 to 0, 1 to 3, 10 to 30, 20 to 60, 180 to 540, 180 to 1440)
        for ((dur, interval) in validCases) {
            if (dur > 0) {
                assertTrue("Expected $dur/$interval to be valid", BlockSchedule.isValidBreakRule(dur, interval))
            }
            val schedule = BlockSchedule(
                id = "valid-$dur-$interval",
                name = "Valid",
                enabled = true,
                daysOfWeek = setOf(DayOfWeek.MONDAY),
                startMinuteOfDay = 9 * 60,
                endMinuteOfDay = 17 * 60,
                breakDurationMinutes = dur,
                breakIntervalMinutes = interval,
            )
            assertEquals(dur, schedule.breakDurationMinutes)
            assertEquals(interval, schedule.breakIntervalMinutes)
        }

        // Invalid ratios and intervals
        val invalidCases = listOf(11 to 30, 15 to 30, 1 to 2, 2 to 5, 181 to 600, 10 to 0, 0 to 30)
        for ((dur, interval) in invalidCases) {
            assertFalse("Expected $dur/$interval to be invalid", BlockSchedule.isValidBreakRule(dur, interval))
            assertThrows(IllegalArgumentException::class.java) {
                BlockSchedule(
                    id = "invalid-$dur-$interval",
                    name = "Invalid",
                    enabled = true,
                    daysOfWeek = setOf(DayOfWeek.MONDAY),
                    startMinuteOfDay = 9 * 60,
                    endMinuteOfDay = 17 * 60,
                    breakDurationMinutes = dur,
                    breakIntervalMinutes = interval,
                )
            }
        }
    }

    private fun atUtc(year: Int, month: Int, day: Int, hour: Int, minute: Int): ZonedDateTime {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, utc)
    }
}
