package io.github.andymantell.thermostat

import io.github.andymantell.thermostat.logic.daylight
import io.github.andymantell.thermostat.logic.epoch
import java.time.LocalDate
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

class SunTest {
    private fun check(date: String, sunrise: Pair<Int, Int>, sunset: Pair<Int, Int>) {
        val day = LocalDate.parse(date)
        val light = daylight(day)
        for ((actual, expected) in listOf(light.sunrise to sunrise, light.sunset to sunset)) {
            val minutes = (actual - epoch(day, expected.first * 60 + expected.second)) / 60
            assertTrue("$date is out by $minutes minutes", abs(minutes) <= 15)
        }
    }

    /** London's times, in the clock time of that day. */
    @Test
    fun `sunrise and sunset are about right all year`() {
        check("2026-12-24", 8 to 5, 15 to 55)
        check("2026-03-20", 6 to 5, 18 to 14)
        check("2026-06-21", 4 to 43, 21 to 21)
        check("2026-09-23", 6 to 48, 18 to 57)
    }
}
