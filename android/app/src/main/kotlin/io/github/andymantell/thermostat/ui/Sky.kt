package io.github.andymantell.thermostat.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import io.github.andymantell.thermostat.logic.daylight
import io.github.andymantell.thermostat.logic.ukDate
import java.time.LocalDate

val NightSky = Color(0xFF17324D)
private val LowSun = Color(0xFFF0A978)
private val DaySky = Color(0xFFA9D3EA)
private val Sun = Color(0xFFFFD65C)
val Moon = Color(0xFFFFF1CF)

/** The colour of the sky at each time it changes on [date]. In between, the colours blend. */
private fun skyChanges(date: LocalDate): List<Pair<Long, Color>> = daylight(date).let {
    listOf(
        it.sunrise - 45 * 60 to NightSky, it.sunrise to LowSun, it.sunrise + 75 * 60 to DaySky,
        it.sunset - 75 * 60 to DaySky, it.sunset to LowSun, it.sunset + 45 * 60 to NightSky,
    )
}

fun skyAt(time: Long): Color {
    val changes = skyChanges(ukDate(time))
    val next = changes.indexOfFirst { it.first > time }
    if (next <= 0) return NightSky
    val (from, before) = changes[next - 1]
    val (to, after) = changes[next]
    return lerp(before, after, (time - from) / (to - from).toFloat())
}

fun isNight(time: Long): Boolean = daylight(ukDate(time)).let { time < it.sunrise || time > it.sunset }

/** A strip of night and day along a graph, from [start] to [end]. Sizes are in dp. */
fun DrawScope.skyStrip(start: Long, end: Long, left: Float, right: Float, top: Float, height: Float, withSunAndMoon: Boolean) {
    fun x(time: Long) = left + (time - start) / (end - start).toFloat() * (right - left)
    val days = generateSequence(ukDate(start)) { it.plusDays(1) }.takeWhile { it <= ukDate(end) }.toList()
    val inside = days.flatMap(::skyChanges).filter { it.first in start..end }
    val stops = listOf(start to skyAt(start)) + inside + (end to skyAt(end))
    drawRoundRect(
        Brush.horizontalGradient(
            *stops.map { (time, colour) -> (time - start) / (end - start).toFloat() to colour }.toTypedArray(),
            startX = left * density, endX = right * density,
        ),
        Offset(left * density, top * density), Size((right - left) * density, height * density), CornerRadius(height / 2 * density),
    )
    if (!withSunAndMoon) return
    val y = (top + height / 2) * density
    for (date in days) {
        val today = daylight(date)
        if (today.noon in start..end) drawCircle(Sun, 5 * density, Offset(x(today.noon) * density, y))
        val midnight = today.noon - 12 * 3600
        if (midnight in start..end) crescent(Offset(x(midnight) * density, y), 5 * density, NightSky)
    }
}

/** A moon, with [sky] showing where it is dark. */
fun DrawScope.crescent(centre: Offset, radius: Float, sky: Color) {
    drawCircle(Moon, radius, centre)
    drawCircle(sky, radius * 0.9f, centre + Offset(radius * 0.55f, -radius * 0.35f))
}
