package com.rinnai.g56scheduler.scheduler

import com.rinnai.g56scheduler.data.ScheduleRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleCalculatorTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun calculatesSameDayAndWrapAroundForRecurringRule() {
        // 2026-12-22 is Tuesday (ISO dayOfWeek = 2)
        val now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

        // Rule on Tue & Thu at 18:30 -> today 18:30
        val sameDay = ScheduleRule(
            name = "晚间",
            hour = 18,
            minute = 30,
            daysOfWeek = listOf(2, 4)
        )
        val expectedToday = ZonedDateTime.of(2026, 12, 22, 18, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedToday, ScheduleCalculator.nextTriggerMillis(sameDay, now, zone))

        // Rule on Mon & Fri at 08:00 -> Fri Dec 25 08:00
        val futureDay = ScheduleRule(
            name = "周一五",
            hour = 8,
            minute = 0,
            daysOfWeek = listOf(1, 5)
        )
        val expectedFri = ZonedDateTime.of(2026, 12, 25, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedFri, ScheduleCalculator.nextTriggerMillis(futureDay, now, zone))
    }

    @Test
    fun avoidsDoubleFireWithinTriggeredSecondAndHandlesOneShot() {
        val exactFire = ZonedDateTime.of(2026, 12, 22, 7, 0, 0, 0, zone).toInstant().toEpochMilli()
        val oneShot = ScheduleRule(
            name = "一次性",
            hour = 7,
            minute = 0,
            daysOfWeek = emptyList()
        )
        val expectedTomorrow = ZonedDateTime.of(2026, 12, 23, 7, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedTomorrow, ScheduleCalculator.nextTriggerMillis(oneShot, exactFire, zone))

        val disabled = oneShot.copy(enabled = false)
        assertNull(ScheduleCalculator.nextTriggerMillis(disabled, exactFire, zone))
    }
}
