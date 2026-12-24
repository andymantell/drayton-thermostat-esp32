package io.github.andymantell.thermostat.logic

import io.github.andymantell.thermostat.model.Change
import io.github.andymantell.thermostat.model.Day
import io.github.andymantell.thermostat.model.Entry
import io.github.andymantell.thermostat.model.MAX_ENTRIES
import io.github.andymantell.thermostat.model.MAX_TEMP
import io.github.andymantell.thermostat.model.MIN_TEMP
import io.github.andymantell.thermostat.model.MINUTES_PER_DAY
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Settings
import io.github.andymantell.thermostat.model.Source
import java.time.LocalDate
import kotlin.math.abs

/** Points on the graph stay this far apart so that they can be told apart and dragged. */
const val POINT_GAP = 45
const val TIME_STEP = 15
private const val LAST_START = MINUTES_PER_DAY - TIME_STEP

/** A schedule entry on the graph. */
data class Point(val date: LocalDate, val minute: Int)

/**
 * Changes made on the graph but not sent yet. They are kept as steps rather than as finished
 * days, because the two ways of saving start from different places: "just this once" copies the
 * day as shown, and "every Thursday" puts only the change into the weekly schedule.
 */
data class GraphEdit(
    val base: Settings,
    private val steps: List<Step> = emptyList(),
    /** Set once a running override is written into the day, which "just this once" then cancels. */
    val flattenedAt: Long? = null,
) {
    sealed interface Step {
        val date: LocalDate

        data class Temp(override val date: LocalDate, val minute: Int, val temp: Int) : Step
        data class Move(override val date: LocalDate, val from: Int, val to: Int, val entry: Entry) : Step
        data class Add(override val date: LocalDate, val entry: Entry) : Step
        data class Remove(override val date: LocalDate, val minute: Int) : Step
    }

    private fun Day.apply(step: Step): Day = when (step) {
        is Step.Temp -> with(find { it.minute == step.minute }?.copy(temp = step.temp) ?: Entry(step.minute, step.temp))
        is Step.Move -> {
            val moved = (find { it.minute == step.from } ?: step.entry).copy(minute = step.to)
            filter { it.minute != step.from }.with(moved)
        }
        is Step.Add -> with(step.entry)
        is Step.Remove -> if (size > 1) without(step.minute) else this
    }

    private val flattened: Map<LocalDate, Day> = flattenedAt?.let { base.flattenOverride(it) }.orEmpty()

    private val days: Map<LocalDate, Day> = steps.fold(flattened) { days, step ->
        days + (step.date to (days[step.date] ?: base.day(step.date)).apply(step))
    }

    val isEmpty: Boolean get() = days.all { (date, day) -> day == base.day(date) }

    /** Dates with a change in them, for the wording of the buttons. */
    val dates: List<LocalDate> = steps.map { it.date }.distinct().sorted()

    /** What the graph shows. */
    val preview: Settings = base.copy(
        dates = base.dates + days,
        override = if (flattenedAt != null) base.override.copy(until = 0) else base.override,
    )

    fun onceChange(now: Long): Change {
        val dates = (base.dates + days)
            .filter { (date, day) -> day != base.weekday(date) }
            .withoutExpired(ukDate(now))
        return Change(
            dates = dates,
            override = if (flattenedAt != null) base.override.copy(until = 0, setAt = now, by = Override.APP) else null,
        )
    }

    fun weeklyChange(now: Long): Change {
        val week = base.week.toMutableList()
        for (step in steps) {
            val i = step.date.dayOfWeek.value - 1
            week[i] = week[i].apply(step)
        }
        return Change(week = week, dates = (base.dates - dates.toSet()).withoutExpired(ukDate(now)))
    }

    private fun plus(step: Step): GraphEdit {
        val last = steps.lastOrNull()
        val joined = when {
            step is Step.Temp && last is Step.Temp && last.date == step.date && last.minute == step.minute ->
                steps.dropLast(1) + step
            step is Step.Move && last is Step.Move && last.date == step.date && last.to == step.from ->
                steps.dropLast(1) + last.copy(to = step.to)
            else -> steps + step
        }
        return copy(steps = joined)
    }

    /** Writes the running override into the days it covers, so that it can be edited. */
    fun flatten(now: Long): GraphEdit =
        if (flattenedAt != null || base.activeOverride(now) == null) this else copy(flattenedAt = now)

    fun setTemp(point: Point, temp: Int): GraphEdit =
        plus(Step.Temp(point.date, point.minute, temp.coerceIn(MIN_TEMP, MAX_TEMP)))

    /** Moves a point as near to [minute] as its neighbours allow. */
    fun move(point: Point, minute: Int, now: Long): GraphEdit {
        val day = preview.day(point.date)
        val i = day.indexOfFirst { it.minute == point.minute }
        if (i < 0) return this
        val running = maxOf(now + 5 * 60, preview.override.until, preview.away.until)
        val soonest = generateSequence(0) { it + TIME_STEP }
            .takeWhile { it < MINUTES_PER_DAY }
            .firstOrNull { epoch(point.date, it) >= running } ?: return this
        val low = maxOf(soonest, day.getOrNull(i - 1)?.let { it.minute + POINT_GAP } ?: 0)
        val high = day.getOrNull(i + 1)?.let { it.minute - POINT_GAP } ?: LAST_START
        // A day set up elsewhere can already be tighter than the gap, so never push a point past where it is.
        val to = minute.coerceIn(minOf(low, point.minute), maxOf(high, point.minute))
        return if (to == point.minute) this else plus(Step.Move(point.date, point.minute, to, day[i]))
    }

    fun remove(point: Point): GraphEdit? =
        if (preview.day(point.date).size < 2) null else plus(Step.Remove(point.date, point.minute))

    sealed interface Added {
        data class Ok(val edit: GraphEdit, val point: Point) : Added
        data class No(val why: String) : Added
    }

    /** Adds a point as near to [wanted] as there is room for, at the temperature already planned there. */
    fun add(wanted: Long, now: Long, horizon: Long): Added {
        val override = base.activeOverride(now)
        if (flattenedAt == null && override != null && wanted < override.until) {
            if (!base.canFlatten(now, horizon)) return Added.No("Go back to the schedule first, then add points.")
            return flatten(now).add(wanted, now, horizon)
        }
        val taken = preview.plan(now - DAY, horizon + DAY).mapNotNull { it.slot?.at }
        val from = maxOf(now + 5 * 60, preview.away.until, preview.override.until)
        val at = generateSequence(Math.ceilDiv(from, STEP) * STEP) { it + STEP }
            .takeWhile { it < horizon }
            .filter { t -> taken.all { abs(it - t) >= POINT_GAP * 60 } }
            .minByOrNull { abs(it - wanted) }
        if (at == null || abs(at - wanted) > 90 * 60) {
            return Added.No("No room there. Points on the graph need $POINT_GAP minutes between them.")
        }
        val time = ukTime(at)
        val point = Point(time.toLocalDate(), time.hour * 60 + time.minute)
        if (preview.day(point.date).size >= MAX_ENTRIES) {
            return Added.No("That day already has $MAX_ENTRIES times, the most a day can have.")
        }
        val entry = Entry(point.minute, preview.scheduledAt(at).entry.temp)
        return Added.Ok(plus(Step.Add(point.date, entry)), point)
    }

    private companion object {
        const val DAY = 24 * 3600L
        const val STEP = TIME_STEP * 60L
    }
}

/** Whether the running override can be written into the days it covers. */
fun Settings.canFlatten(now: Long, horizon: Long): Boolean =
    activeAway(now) == null && (activeOverride(now)?.let { it.until < horizon } ?: false)

/** The days a running override covers, rewritten to include it. */
fun Settings.flattenOverride(now: Long): Map<LocalDate, Day> {
    val running = activeOverride(now) ?: return emptyMap()
    val start = ukTime(now).let { Point(it.toLocalDate(), it.hour * 60 + it.minute) }
    val end = ukTime(running.until).let { Point(it.toLocalDate(), it.hour * 60 + it.minute) }
    val after = scheduledAt(running.until).entry
    return generateSequence(start.date) { it.plusDays(1) }.takeWhile { it <= end.date }.associateWith { date ->
        var day = day(date).filter {
            val at = epoch(date, it.minute)
            at < epoch(start.date, start.minute) || at >= running.until
        }
        // Only the first day needs the temperature itself, unless a later one is left with nothing.
        if (date == start.date) day = day.with(Entry(start.minute, running.target))
        if (date == end.date) day = day.with(after.copy(minute = end.minute))
        day.ifEmpty { listOf(Entry(0, running.target)) }
    }
}

/** The segments of the plan that can be dragged up and down. */
fun Planned.canDrag(settings: Settings, now: Long, horizon: Long): Boolean = when (source) {
    Source.Schedule -> slot != null && slot.at >= settings.away.until
    Source.Override -> settings.canFlatten(now, horizon)
    else -> false
}
