package io.github.andymantell.thermostat

import io.github.andymantell.thermostat.logic.nextChange
import io.github.andymantell.thermostat.logic.overrideEnd
import io.github.andymantell.thermostat.logic.plan
import io.github.andymantell.thermostat.logic.scheduledAt
import io.github.andymantell.thermostat.logic.targetAt
import io.github.andymantell.thermostat.logic.without
import io.github.andymantell.thermostat.logic.withoutExpired
import io.github.andymantell.thermostat.model.Away
import io.github.andymantell.thermostat.model.Day
import io.github.andymantell.thermostat.model.Source
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleTest {
    @Test
    fun `the last temperature of a day runs past midnight`() {
        assertEquals(160, SETTINGS.scheduledAt(at(FRIDAY, "03:00")).entry.temp)
        assertEquals(200, SETTINGS.scheduledAt(at(FRIDAY, "06:30")).entry.temp)
        assertEquals(at(FRIDAY, "06:30"), SETTINGS.nextChange(at(THURSDAY, "23:00")).at)
    }

    @Test
    fun `a temporary change lasts until bedtime`() {
        assertEquals(at(THURSDAY, "22:30"), SETTINGS.overrideEnd(at(THURSDAY, "07:00")))
        assertEquals(at(THURSDAY, "22:30"), SETTINGS.overrideEnd(at(THURSDAY, "18:00")))
    }

    @Test
    fun `after bedtime it lasts until morning`() {
        assertEquals(at(FRIDAY, "06:30"), SETTINGS.overrideEnd(at(THURSDAY, "23:00")))
        assertEquals(at(FRIDAY, "06:30"), SETTINGS.overrideEnd(at(FRIDAY, "02:00")))
    }

    @Test
    fun `without a bedtime in the next day it lasts until the next change`() {
        val s = SETTINGS.copy(week = List(6) { day("06:30 200", "17:00 205") } + listOf(day("08:00 200", "22:30 160 bed")))
        assertEquals(at(THURSDAY, "17:00"), s.overrideEnd(at(THURSDAY, "07:00")))
    }

    @Test
    fun `a bedtime after midnight is found in the next day's list`() {
        val s = SETTINGS.copy(dates = mapOf(THURSDAY to day("06:30 200"), FRIDAY to day("00:30 160 bed", "08:00 200")))
        assertEquals(at(FRIDAY, "00:30"), s.overrideEnd(at(THURSDAY, "18:00")))
    }

    @Test
    fun `off comes before an override, which comes before Away, which comes before the schedule`() {
        val now = at(THURSDAY, "18:00")
        val away = SETTINGS.copy(away = Away(150, at(FRIDAY, "16:00")))
        val both = away.held(210, at(THURSDAY, "22:30"))
        assertEquals(Source.Schedule to 205, SETTINGS.targetAt(now).let { it.source to it.temp })
        assertEquals(Source.Away to 150, away.targetAt(now).let { it.source to it.temp })
        assertEquals(Source.Override to 210, both.targetAt(now).let { it.source to it.temp })
        assertEquals(Source.Away, both.targetAt(at(THURSDAY, "22:30")).source)
        assertEquals(Source.Off, both.copy(heatingOn = false).targetAt(now).source)
        assertEquals(emptyList<Any>(), both.copy(heatingOn = false).plan(now, now + 86_400))
    }

    @Test
    fun `the plan runs without gaps through an override and Away`() {
        val now = at(THURSDAY, "18:00")
        val plan = SETTINGS.copy(away = Away(150, at(FRIDAY, "16:00"))).held(210, at(THURSDAY, "22:30"))
            .plan(now, now + 48 * 3600)
        assertEquals(listOf(210, 150, 170, 205, 160), plan.map { it.temp }.take(5))
        assertEquals(now, plan.first().start)
        assertEquals(now + 48 * 3600, plan.last().end)
        plan.zipWithNext().forEach { (a, b) -> assertEquals(a.end, b.start) }
    }

    @Test
    fun `schedule times stay put when the clocks change`() {
        // 28 March 2027: clocks go forward at 01:00 UTC.
        val sunday = LocalDate.of(2027, 3, 28)
        assertEquals(7 * 3600L, at(sunday, "08:00") - at(sunday, "00:00"))
        assertEquals(at(sunday, "08:00"), SETTINGS.nextChange(at(sunday, "00:30")).at)
        val october = LocalDate.of(2027, 10, 31)
        val plan = SETTINGS.plan(at(october, "00:00"), at(october, "23:00"))
        assertEquals(at(october, "08:00"), plan[1].start)
        assertEquals(24 * 3600L, plan.last().end - plan.first().start)
    }

    @Test
    fun `removing bedtime gives it to the last change left`() {
        assertEquals(day("06:30 200", "08:30 170", "17:00 205 bed"), WORKDAY.without(min("22:30")))
        assertEquals(day("06:30 200", "17:00 205", "22:30 160 bed"), WORKDAY.without(min("08:30")))
    }

    @Test
    fun `replacement days are dropped once the following day is over`() {
        val dates = mapOf(THURSDAY to WORKDAY)
        assertEquals(dates, dates.withoutExpired(FRIDAY))
        assertEquals(emptyMap<LocalDate, Any>(), dates.withoutExpired(FRIDAY.plusDays(1)))
    }

    @Test
    fun `settings the thermostat would refuse are caught`() {
        assertNull(SETTINGS.problem())
        fun week(d: Day) = SETTINGS.copy(week = List(7) { d })
        assertNotNull(week(emptyList()).problem())
        assertNotNull(week(day("06:30 200")).problem())
        assertNotNull(week(day("06:30 305 bed")).problem())
        assertNotNull(week(day("08:30 200", "06:30 160 bed")).problem())
        assertNotNull(week(List(11) { "%02d:00 200 bed".format(it) }.let { day(*it.toTypedArray()) }).problem())
        assertNotNull(SETTINGS.copy(dates = (0..7L).associate { THURSDAY.plusDays(it) to WORKDAY }).problem())
    }
}
