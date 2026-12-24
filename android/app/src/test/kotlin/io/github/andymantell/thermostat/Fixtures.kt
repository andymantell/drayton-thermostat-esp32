package io.github.andymantell.thermostat

import io.github.andymantell.thermostat.logic.epoch
import io.github.andymantell.thermostat.model.Day
import io.github.andymantell.thermostat.model.Entry
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Settings
import java.time.LocalDate

val THURSDAY: LocalDate = LocalDate.of(2026, 12, 24)
val FRIDAY: LocalDate = THURSDAY.plusDays(1)

fun min(time: String) = time.split(":").let { it[0].toInt() * 60 + it[1].toInt() }
fun at(date: LocalDate, time: String) = epoch(date, min(time))

/** "22:30 160 bed" and so on. */
fun day(vararg entries: String): Day = entries.map {
    val parts = it.split(" ")
    Entry(min(parts[0]), parts[1].toInt(), parts.size > 2)
}

val WORKDAY = day("06:30 200", "08:30 170", "17:00 205", "22:30 160 bed")
val SETTINGS = Settings(
    heatingOn = true,
    fallback = 160,
    week = List(5) { WORKDAY } + listOf(day("08:00 200", "23:00 160 bed"), day("08:00 200", "22:30 160 bed")),
)

fun Settings.held(target: Int, until: Long, setAt: Long = 0) = copy(override = Override(target, until, setAt, Override.APP))
