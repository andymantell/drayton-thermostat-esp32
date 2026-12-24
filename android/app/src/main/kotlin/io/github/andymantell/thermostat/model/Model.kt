package io.github.andymantell.thermostat.model

import java.time.LocalDate
import java.time.ZoneId

/** Schedule times are UK local time, wherever the phone is. */
val UK: ZoneId = ZoneId.of("Europe/London")

const val MIN_TEMP = 50
const val MAX_TEMP = 300
const val TEMP_STEP = 5
const val MAX_ENTRIES = 10
const val MAX_DATES = 7
const val MINUTES_PER_DAY = 24 * 60

/** Each floor is one AWS IoT "thing". */
enum class Floor(val thing: String, val label: String) {
    Upstairs("upstairs", "Upstairs"),
    Downstairs("downstairs", "Downstairs");

    val other: Floor get() = if (this == Upstairs) Downstairs else Upstairs
}

/**
 * One change in a day's schedule. [minute] counts from midnight, UK time. Every temperature
 * in the app is whole tenths of a degree, so 205 is 20.5 °C.
 */
data class Entry(val minute: Int, val temp: Int, val bed: Boolean = false)

typealias Day = List<Entry>

/** Holds [target] until [until], in epoch seconds. An [until] in the past, or 0, means none. */
data class Override(val target: Int, val until: Long, val setAt: Long, val by: String) {
    companion object {
        const val APP = "app"
        const val DEVICE = "device"
    }
}

data class Away(val target: Int, val until: Long)

/** The `settings` shadow, described in docs/aws-link-design.md. */
data class Settings(
    val heatingOn: Boolean,
    val fallback: Int,
    /** Seven days, Monday first. */
    val week: List<Day>,
    /** Replacement days, by UK date. */
    val dates: Map<LocalDate, Day> = emptyMap(),
    val override: Override = Override(160, 0, 0, Override.APP),
    val away: Away = Away(150, 0),
) {
    fun weekday(date: LocalDate): Day = week[date.dayOfWeek.value - 1]

    /** What applies on [date]: its replacement day if it has one, or its weekday. */
    fun day(date: LocalDate): Day = dates[date] ?: weekday(date)

    fun activeOverride(now: Long): Override? = override.takeIf { it.until > now }

    fun activeAway(now: Long): Away? = away.takeIf { it.until > now }

    /** Why a thermostat would refuse these settings, or null if they are fine. */
    fun problem(): String? {
        if (week.size != 7) return "The week doesn't have seven days."
        val temps = MIN_TEMP..MAX_TEMP
        if (fallback !in temps || override.target !in temps || away.target !in temps) return RANGE
        for (day in week + dates.values) {
            if (day.isEmpty()) return "Each day needs at least one time."
            if (day.size > MAX_ENTRIES) return "A day can have at most $MAX_ENTRIES times."
            if (day.any { it.temp !in temps }) return RANGE
            if (day.any { it.minute !in 0 until MINUTES_PER_DAY }) return "A time is out of range."
            if (day.zipWithNext().any { (a, b) -> a.minute >= b.minute }) return "Times are out of order."
        }
        if (week.none { day -> day.any { it.bed } }) return "The week needs at least one bedtime."
        if (dates.size > MAX_DATES) return "At most $MAX_DATES dates can be changed at once."
        return null
    }

    private companion object {
        const val RANGE = "Temperatures must be between 5° and 30°."
    }
}

/** A write to the `settings` shadow. Only the parts that are set are sent. */
data class Change(
    val heatingOn: Boolean? = null,
    val fallback: Int? = null,
    val week: List<Day>? = null,
    val dates: Map<LocalDate, Day>? = null,
    val override: Override? = null,
    val away: Away? = null,
) {
    fun applyTo(s: Settings) = Settings(
        heatingOn ?: s.heatingOn,
        fallback ?: s.fallback,
        week ?: s.week,
        dates ?: s.dates,
        override ?: s.override,
        away ?: s.away,
    )
}

enum class Source(val wire: String) {
    Schedule("schedule"),
    Override("override"),
    Away("away"),
    Fallback("fallback"),
    Off("off"),
    Waiting("waiting"),
    Fault("fault"),
}

/** The `status` shadow. */
data class Status(
    /** Null when the sensor has failed. */
    val temp: Int?,
    val humidity: Int?,
    val target: Int?,
    val source: Source,
    /** Asking for heat. The radio link is one-way, so this doesn't prove that the boiler is on. */
    val calling: Boolean,
    val error: String,
    val cold: Int,
    val uptime: Long,
    val rssi: Int,
    val firmware: String,
)

data class Reading(val time: Long, val temp: Int?, val humidity: Int?)

/** The `history` shadow, one reading every [step] seconds. */
data class History(val step: Long, val readings: List<Reading>)

/** The `settings` shadow with both sides. [version] guards against overwriting someone else's change. */
data class SettingsShadow(val desired: Settings, val reported: Settings?, val version: Long)

/** [lastSeen] is the time AWS received it, so it doesn't depend on the thermostat's clock. */
data class StatusShadow(val status: Status, val lastSeen: Long)
