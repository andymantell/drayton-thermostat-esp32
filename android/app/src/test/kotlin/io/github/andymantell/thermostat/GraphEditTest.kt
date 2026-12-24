package io.github.andymantell.thermostat

import io.github.andymantell.thermostat.logic.GraphEdit
import io.github.andymantell.thermostat.logic.Point
import io.github.andymantell.thermostat.logic.plan
import io.github.andymantell.thermostat.logic.targetAt
import io.github.andymantell.thermostat.model.Away
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphEditTest {
    private val now = at(THURSDAY, "18:10")
    private val horizon = now + 48 * 3600
    private val bedtime = Point(THURSDAY, min("22:30"))

    @Test
    fun `just this once replaces that date and leaves the week alone`() {
        val change = GraphEdit(SETTINGS).setTemp(Point(FRIDAY, min("06:30")), 215).onceChange(now)
        assertEquals(mapOf(FRIDAY to day("06:30 215", "08:30 170", "17:00 205", "22:30 160 bed")), change.dates)
        assertNull(change.week)
        assertNull(change.override)
    }

    @Test
    fun `every Friday changes the week and drops that date's replacement`() {
        val base = SETTINGS.copy(dates = mapOf(FRIDAY to day("06:30 200", "12:00 190", "22:30 160 bed")))
        val change = GraphEdit(base).setTemp(Point(FRIDAY, min("06:30")), 215).weeklyChange(now)
        assertEquals(day("06:30 215", "08:30 170", "17:00 205", "22:30 160 bed"), change.week!![4])
        assertEquals(WORKDAY, change.week[3])
        assertTrue(change.dates!!.isEmpty())
    }

    @Test
    fun `putting a point back leaves nothing to save`() {
        val edit = GraphEdit(SETTINGS).setTemp(bedtime, 170)
        assertTrue(!edit.isEmpty)
        assertTrue(edit.setTemp(bedtime, 160).isEmpty)
    }

    @Test
    fun `points keep their distance and their bedtime when moved`() {
        val late = GraphEdit(SETTINGS).move(bedtime, min("23:59"), now)
        assertEquals(day("06:30 200", "08:30 170", "17:00 205", "23:45 160 bed"), late.preview.day(THURSDAY))
        val early = GraphEdit(SETTINGS).move(Point(FRIDAY, min("08:30")), min("05:00"), now)
        assertEquals(min("07:15"), early.preview.day(FRIDAY)[1].minute)
    }

    @Test
    fun `a point can't be moved into the past`() {
        val edit = GraphEdit(SETTINGS).move(bedtime, min("12:00"), now)
        assertEquals(min("18:15"), edit.preview.day(THURSDAY).last().minute)
    }

    @Test
    fun `dragging a time in several goes is one change to the week`() {
        val edit = GraphEdit(SETTINGS).move(bedtime, min("22:45"), now)
            .move(Point(THURSDAY, min("22:45")), min("23:15"), now)
        assertEquals(day("06:30 200", "08:30 170", "17:00 205", "23:15 160 bed"), edit.weeklyChange(now).week!![3])
    }

    @Test
    fun `an added point takes the temperature already planned`() {
        val added = GraphEdit(SETTINGS).add(at(FRIDAY, "12:04"), now, horizon) as GraphEdit.Added.Ok
        assertEquals(Point(FRIDAY, min("12:00")), added.point)
        assertEquals(170, added.edit.preview.day(FRIDAY)[2].temp)
        // It isn't bedtime, even when it comes after it.
        val late = GraphEdit(SETTINGS).add(at(THURSDAY, "23:30"), now, horizon) as GraphEdit.Added.Ok
        assertEquals(listOf(min("22:30")), late.edit.preview.day(THURSDAY).filter { it.bed }.map { it.minute })
    }

    @Test
    fun `a day never has more than ten points`() {
        var edit = GraphEdit(SETTINGS)
        repeat(6) { edit = (edit.add(at(FRIDAY, "09:30") + it * 3600, now, horizon) as GraphEdit.Added.Ok).edit }
        assertEquals(10, edit.preview.day(FRIDAY).size)
        assertTrue(edit.add(at(FRIDAY, "18:30"), now, horizon) is GraphEdit.Added.No)
    }

    @Test
    fun `just this once under an override writes what the graph shows and cancels it`() {
        val held = SETTINGS.held(210, at(THURSDAY, "22:30"))
        val edit = GraphEdit(held).flatten(now).setTemp(Point(THURSDAY, min("18:10")), 220)
        val change = edit.onceChange(now)
        assertEquals(day("06:30 200", "08:30 170", "17:00 205", "18:10 220", "22:30 160 bed"), change.dates!![THURSDAY])
        assertEquals(Override(210, 0, now, "app"), change.override)
        assertEquals(220, change.applyTo(held).targetAt(now).temp)
    }

    @Test
    fun `writing an override into the day doesn't change the plan`() {
        for (until in listOf(at(THURSDAY, "19:25"), at(THURSDAY, "22:30"), at(THURSDAY, "23:40"), at(FRIDAY, "06:30"), at(FRIDAY, "09:10"))) {
            val held = SETTINGS.held(210, until)
            val flat = GraphEdit(held).flatten(now).preview
            fun temps(s: Settings) =
                (now until horizon step 300).map { s.targetAt(it).temp }
            assertEquals(temps(held), temps(flat))
            assertNull(flat.problem())
        }
    }

    @Test
    fun `every week under an override only stores the dragged change`() {
        val held = SETTINGS.held(210, at(THURSDAY, "22:30"))
        val added = GraphEdit(held).add(at(THURSDAY, "20:00"), now, horizon) as GraphEdit.Added.Ok
        val change = added.edit.setTemp(added.point, 190).weeklyChange(now)
        assertEquals(day("06:30 200", "08:30 170", "17:00 205", "20:00 190", "22:30 160 bed"), change.week!![3])
        assertNull(change.override)
    }

    @Test
    fun `a change after an override leaves it running`() {
        val held = SETTINGS.held(210, at(THURSDAY, "22:30"))
        val edit = GraphEdit(held).setTemp(bedtime, 170)
        assertNull(edit.onceChange(now).override)
        assertEquals(210, edit.preview.targetAt(now).temp)
    }

    @Test
    fun `points can't be added or moved into an Away period`() {
        val away = SETTINGS.copy(away = Away(150, at(FRIDAY, "16:00")))
        assertTrue(GraphEdit(away).add(at(FRIDAY, "10:00"), now, horizon) is GraphEdit.Added.No)
        val moved = GraphEdit(away).move(Point(FRIDAY, min("17:00")), min("12:00"), now)
        assertEquals(min("16:00"), moved.preview.day(FRIDAY).first { it.temp == 205 }.minute)
    }

    @Test
    fun `removing a point joins its neighbours`() {
        val edit = GraphEdit(SETTINGS).remove(Point(FRIDAY, min("08:30")))!!
        assertEquals(200, edit.preview.targetAt(at(FRIDAY, "12:00")).temp)
        assertNotEquals(SETTINGS.plan(now, horizon).size, edit.preview.plan(now, horizon).size)
        assertNull(GraphEdit(SETTINGS.copy(dates = mapOf(FRIDAY to day("06:30 200")))).remove(Point(FRIDAY, min("06:30"))))
    }
}
