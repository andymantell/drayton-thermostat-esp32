package io.github.andymantell.thermostat.logic

import io.github.andymantell.thermostat.model.Entry
import io.github.andymantell.thermostat.model.Settings
import io.github.andymantell.thermostat.model.Source
import io.github.andymantell.thermostat.model.UK
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

private const val DAY_SECONDS = 24 * 3600L

fun ukTime(epoch: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochSecond(epoch), UK)

fun ukDate(epoch: Long): LocalDate = ukTime(epoch).toLocalDate()

/** Epoch seconds of a local time. A time skipped when the clocks go forward moves on by an hour. */
fun epoch(date: LocalDate, minute: Int): Long =
    date.atTime(minute / 60, minute % 60).atZone(UK).toEpochSecond()

data class Scheduled(val at: Long, val date: LocalDate, val entry: Entry)

/** A stretch of the future at one temperature. [slot] is the schedule entry behind it, if any. */
data class Planned(val start: Long, val end: Long, val temp: Int, val source: Source, val slot: Scheduled?)

data class Target(val source: Source, val temp: Int?, val until: Long? = null)

private fun Settings.scheduled(from: LocalDate, to: LocalDate): List<Scheduled> =
    generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }
        .flatMap { date -> day(date).map { Scheduled(epoch(date, it.minute), date, it) } }
        .toList()

/** The entry that is running at [now]. It may have started the day before. */
fun Settings.scheduledAt(now: Long): Scheduled {
    val today = ukDate(now)
    return scheduled(today.minusDays(1), today).last { it.at <= now }
}

fun Settings.nextChange(now: Long): Scheduled {
    val today = ukDate(now)
    return scheduled(today, today.plusDays(1)).first { it.at > now }
}

/** Bedtime, if a temporary change made now would last until then. */
fun Settings.nextBedtime(now: Long): Long? {
    if (scheduledAt(now).entry.bed) return null
    val today = ukDate(now)
    return scheduled(today, today.plusDays(1))
        .firstOrNull { it.at > now && it.entry.bed && it.at <= now + DAY_SECONDS }?.at
}

/**
 * When a temporary change made at [now] ends: bedtime, or the next scheduled change if bedtime
 * has passed or is more than a day away. The thermostat uses the same rule.
 */
fun Settings.overrideEnd(now: Long): Long = nextBedtime(now) ?: nextChange(now).at

/** What a working thermostat that knows the time does with these settings. */
fun Settings.targetAt(now: Long): Target {
    if (!heatingOn) return Target(Source.Off, null)
    activeOverride(now)?.let { return Target(Source.Override, it.target, it.until) }
    activeAway(now)?.let { return Target(Source.Away, it.target, it.until) }
    return Target(Source.Schedule, scheduledAt(now).entry.temp, nextChange(now).at)
}

/** The planned temperatures between two times, as drawn in grey on the graph. */
fun Settings.plan(from: Long, to: Long): List<Planned> {
    if (!heatingOn) return emptyList()
    val entries = scheduled(ukDate(from).minusDays(1), ukDate(to))
    val base = entries.mapIndexedNotNull { i, e ->
        val start = maxOf(from, e.at)
        val end = minOf(to, entries.getOrNull(i + 1)?.at ?: to)
        if (end > start) Planned(start, end, e.entry.temp, Source.Schedule, e) else null
    }
    fun List<Planned>.cover(until: Long, temp: Int, source: Source): List<Planned> {
        if (until <= from) return this
        val end = minOf(until, to)
        return listOf(Planned(from, end, temp, source, null)) +
            filter { it.end > end }.map { if (it.start < end) it.copy(start = end) else it }
    }
    return base.cover(away.until, away.target, Source.Away)
        .cover(override.until, override.target, Source.Override)
}
