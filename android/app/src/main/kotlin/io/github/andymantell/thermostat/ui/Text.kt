package io.github.andymantell.thermostat.ui

import io.github.andymantell.thermostat.logic.ukTime
import io.github.andymantell.thermostat.model.ShadowJson
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val SHORT_DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/** A set temperature: 20° or 20.5°. */
fun degrees(tenths: Int): String =
    if (tenths % 10 == 0) "${tenths / 10}°" else exactDegrees(tenths)

/** A measured temperature, always with its decimal: 20.0°. */
fun exactDegrees(tenths: Int): String = "%.1f°".format(Locale.UK, tenths / 10.0)

fun minuteText(minute: Int): String = ShadowJson.time(minute)

fun clockTime(epoch: Long): String = TIME.format(ukTime(epoch))

fun dateText(date: LocalDate): String = SHORT_DATE.format(date)

/** 22:30, 06:30 tomorrow, or 16:00 on Sun 27 Dec. */
fun whenText(epoch: Long, now: Long): String {
    val date = ukTime(epoch).toLocalDate()
    return clockTime(epoch) + when (ChronoUnit.DAYS.between(ukTime(now).toLocalDate(), date)) {
        0L -> ""
        1L -> " tomorrow"
        else -> " on ${dateText(date)}"
    }
}

fun agoText(epoch: Long, now: Long): String {
    val minutes = (now - epoch) / 60
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> (minutes / 60).let { if (it == 1L) "1 hour ago" else "$it hours ago" }
        else -> "at ${whenText(epoch, now)}"
    }
}

fun durationText(seconds: Long): String = when {
    seconds < 3600 -> "${seconds / 60} min"
    seconds < 2 * 86_400 -> "${seconds / 3600} hours"
    else -> "${seconds / 86_400} days"
}

/** Monday is 0. */
fun dayName(index: Int): String = java.time.DayOfWeek.of(index + 1).getDisplayName(TextStyle.FULL, Locale.UK)

fun shortDayName(index: Int): String = java.time.DayOfWeek.of(index + 1).getDisplayName(TextStyle.SHORT, Locale.UK)

val LocalDate.dayIndex: Int get() = dayOfWeek.value - 1

/** Up to 60% is good, up to 70% is damp, and above that is badly damp. */
enum class Damp(val drops: Int, val label: String?) {
    Good(1, null),
    Yes(2, "damp"),
    Badly(3, "badly damp"),
}

fun dampness(humidity: Int): Damp = when {
    humidity > 70 -> Damp.Badly
    humidity > 60 -> Damp.Yes
    else -> Damp.Good
}
