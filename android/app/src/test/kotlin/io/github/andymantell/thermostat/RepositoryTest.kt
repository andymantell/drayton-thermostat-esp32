package io.github.andymantell.thermostat

import io.github.andymantell.thermostat.data.HeatingRepository
import io.github.andymantell.thermostat.data.Outcome
import io.github.andymantell.thermostat.data.Push
import io.github.andymantell.thermostat.data.SimulatedHouse
import io.github.andymantell.thermostat.data.Situation
import io.github.andymantell.thermostat.logic.nextBedtime
import io.github.andymantell.thermostat.model.Change
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Source
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app's side and the simulated thermostats working together. */
@OptIn(ExperimentalCoroutinesApi::class)
class RepositoryTest {
    private var millis = at(THURSDAY, "18:10") * 1000
    private val house = SimulatedHouse({ millis })
    private val down = Floor.Downstairs
    private val up = Floor.Upstairs

    private fun test(block: suspend TestScope.(HeatingRepository) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val repository = HeatingRepository(house, this)
        repository.refresh(withHistory = true)
        block(repository)
    }

    /** Lets a sent change reach the thermostats. */
    private suspend fun HeatingRepository.deliver() {
        millis += 2000
        refresh(withHistory = true)
    }

    private fun HeatingRepository.settings(floor: Floor) = state.value.floor(floor).settings!!
    private fun HeatingRepository.status(floor: Floor) = state.value.floor(floor).status!!.status
    private fun override(target: Int, until: Long = house.now() + 3600) = Override(target, until, house.now(), Override.APP)

    @Test
    fun `a full history is there from the start`() = test { r ->
        val history = r.state.value.floor(down).history!!
        assertEquals(288, history.readings.size)
        assertTrue(history.readings.all { it.temp!! in 140..230 })
        assertTrue(house.now() - history.readings.last().time < 600)
    }

    @Test
    fun `a change is sent, then confirmed by the thermostat`() = test { r ->
        assertTrue(r.state.value.floor(down).confirmed)
        assertEquals(Outcome.Sent, r.send(down, Change(override = override(215)), r.settings(down)).await())
        assertEquals(215, r.settings(down).override.target)
        assertFalse(r.state.value.floor(down).confirmed)
        r.deliver()
        assertTrue(r.state.value.floor(down).confirmed)
        assertEquals(Source.Override, r.status(down).source)
        assertEquals(215, r.status(down).target)
    }

    @Test
    fun `several quick presses are sent as one`() = test { r ->
        val before = house.settings(down).version
        val seen = r.settings(down)
        for (t in listOf(210, 215, 220)) r.nudge(down, override(t), seen) {}
        assertEquals(220, r.settings(down).override.target)
        assertEquals(before, house.settings(down).version)
        advanceTimeBy(700)
        assertEquals(before + 1, house.settings(down).version)
        assertEquals(220, house.settings(down).desired.override.target)
        assertTrue(r.state.value.floor(down).sending.isEmpty())
    }

    @Test
    fun `an edit goes through if only the override changed meanwhile`() = test { r ->
        val seen = r.settings(down)
        house.update(down, Change(override = override(220)), house.settings(down).version)
        assertEquals(Outcome.Sent, r.send(down, Change(fallback = 170), seen).await())
        assertEquals(220, house.settings(down).desired.override.target)
        assertEquals(170, house.settings(down).desired.fallback)
    }

    @Test
    fun `an edit is refused if the schedule changed meanwhile`() = test { r ->
        val seen = r.settings(down)
        house.play(Situation.EditedElsewhere)
        val theirs = house.settings(down).desired.week
        assertEquals(Outcome.Conflict, r.send(down, Change(week = List(7) { WORKDAY }), seen).await())
        assertEquals(theirs, house.settings(down).desired.week)
        assertEquals(theirs, r.settings(down).week)
    }

    @Test
    fun `invalid settings are never sent`() = test { r ->
        assertEquals(Outcome.Refused, r.send(down, Change(fallback = 400), null).await())
        assertEquals(160, r.settings(down).fallback)
    }

    @Test
    fun `without a connection the last readings stay and the change is dropped`() = test { r ->
        house.play(Situation.PhoneOffline)
        assertEquals(Outcome.Offline, r.send(down, Change(fallback = 170), r.settings(down)).await())
        r.refresh(withHistory = true)
        assertTrue(r.state.value.phoneOffline)
        assertEquals(160, r.settings(down).fallback)
        house.backToNormal()
        r.refresh(withHistory = true)
        assertFalse(r.state.value.phoneOffline)
    }

    @Test
    fun `turning the heating off keeps trying until both floors have it`() = test { r ->
        r.startAway(150, house.now() + 86_400)
        r.deliver()
        house.play(Situation.PhoneOffline)
        r.setHeating(false)
        advanceTimeBy(11_000)
        house.backToNormal()
        assertTrue(house.settings(up).desired.heatingOn)
        advanceTimeBy(6000)
        for (floor in Floor.entries) assertFalse(house.settings(floor).desired.heatingOn)
        r.deliver()
        for (floor in Floor.entries) {
            assertEquals(Source.Off, r.status(floor).source)
            assertFalse(r.status(floor).calling)
            assertEquals(0L, r.settings(floor).away.until)
        }
    }

    @Test
    fun `Away covers both floors and a change during it goes back to Away`() = test { r ->
        r.startAway(150, house.now() + 3 * 86_400)
        r.deliver()
        for (floor in Floor.entries) assertEquals(Source.Away to 150, r.status(floor).let { it.source to it.target })
        val until = r.settings(down).nextBedtime(house.now())!!
        r.send(down, Change(override = override(200, until)), r.settings(down)).await()
        r.deliver()
        assertEquals(Source.Override, r.status(down).source)
        repeat(5) { house.skipHour() }
        r.deliver()
        assertEquals(Source.Away, r.status(down).source)
    }

    @Test
    fun `the notification button doesn't cancel a newer change`() = test { r ->
        val first = override(210)
        r.send(down, Change(override = first), null).await()
        millis += 60_000
        r.send(down, Change(override = override(220)), null).await()
        assertEquals(Outcome.Conflict, r.cancelOverride(down, first.setAt))
        assertEquals(220, r.settings(down).override.target)
        assertEquals(Outcome.Sent, r.cancelOverride(down, r.settings(down).override.setAt))
        assertNull(r.settings(down).activeOverride(house.now()))
    }

    @Test
    fun `an offline thermostat catches up when it returns, and warns after six hours`() = test { r ->
        val pushes = mutableListOf<Push>()
        val job = launch { house.pushes.collect { pushes += it } }
        house.play(Situation.Offline)
        r.send(down, Change(fallback = 170), null).await()
        r.deliver()
        assertFalse(r.state.value.floor(down).confirmed)
        repeat(6) { house.skipHour() }
        assertEquals(1, pushes.filterIsInstance<Push.Offline>().size)
        house.backToNormal()
        r.deliver()
        assertTrue(r.state.value.floor(down).confirmed)
        assertTrue(pushes.last() is Push.Online)
        job.cancel()
    }

    @Test
    fun `a cold room is warned about daily until the heating is on`() = test { r ->
        val pushes = mutableListOf<Push>()
        val job = launch { house.pushes.collect { pushes += it } }
        house.play(Situation.Cold)
        assertEquals(1, pushes.count { it is Push.Cold })
        r.refresh(withHistory = true)
        assertFalse(r.status(up).calling)
        r.setHeating(true)
        r.deliver()
        assertTrue(pushes.last() is Push.ColdCleared)
        assertTrue(r.status(up).calling)
        job.cancel()
    }

    @Test
    fun `a thermostat that doesn't know the time holds its fallback`() = test { r ->
        house.play(Situation.TimeUnknown)
        r.refresh(withHistory = true)
        assertEquals(Source.Fallback to 160, r.status(down).let { it.source to it.target })
        house.play(Situation.SensorFault)
        r.refresh(withHistory = true)
        assertEquals(Source.Fault, r.status(down).source)
        assertNull(r.status(down).temp)
        assertNotEquals(Source.Fault, r.status(up).source)
    }

    @Test
    fun `settings survive a restart`() = test { r ->
        val saved = mutableMapOf<Floor, String>()
        val store = object : SimulatedHouse.Store {
            override fun load(floor: Floor) = saved[floor]
            override fun save(floor: Floor, settings: String) {
                saved[floor] = settings
            }
        }
        val first = SimulatedHouse({ millis }, store)
        first.update(down, Change(fallback = 185), first.settings(down).version)
        assertEquals(185, SimulatedHouse({ millis }, store).settings(down).desired.fallback)
        assertEquals(160, r.settings(down).fallback)
    }
}
