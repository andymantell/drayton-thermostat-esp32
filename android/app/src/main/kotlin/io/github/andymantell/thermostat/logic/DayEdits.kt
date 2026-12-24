package io.github.andymantell.thermostat.logic

import io.github.andymantell.thermostat.model.Day
import io.github.andymantell.thermostat.model.Entry
import io.github.andymantell.thermostat.model.Settings
import java.time.LocalDate

/** Adds [entry], replacing any other at the same time. */
fun Day.with(entry: Entry): Day = (filter { it.minute != entry.minute } + entry).sortedBy { it.minute }

/** Removes the entry at [minute]. If it was the day's bedtime, the last one left takes that over. */
fun Day.without(minute: Int): Day {
    val removed = find { it.minute == minute } ?: return this
    val rest = this - removed
    return if (removed.bed && rest.isNotEmpty() && rest.none { it.bed }) {
        rest.dropLast(1) + rest.last().copy(bed = true)
    } else {
        rest
    }
}

/** Drops replacement days once the day after them is over, as their last temperature can run past midnight. */
fun Map<LocalDate, Day>.withoutExpired(today: LocalDate): Map<LocalDate, Day> =
    filterKeys { it >= today.minusDays(1) }

fun Settings.changedDates(today: LocalDate): List<LocalDate> = dates.keys.filter { it >= today }.sorted()
