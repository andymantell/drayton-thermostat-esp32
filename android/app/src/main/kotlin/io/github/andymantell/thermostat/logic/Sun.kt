package io.github.andymantell.thermostat.logic

import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

data class Daylight(val sunrise: Long, val sunset: Long) {
    val noon get() = (sunrise + sunset) / 2
}

/** Sunrise and sunset in the middle of England, to within a few minutes. Only used for decoration. */
fun daylight(date: LocalDate): Daylight {
    fun rad(degrees: Double) = degrees * PI / 180
    val latitude = rad(52.0)
    val west = 1.0
    // The sunrise equation, counting days from noon on 1 January 2000.
    val day = date.toEpochDay() - 10957 + west / 360
    val anomaly = 357.5291 + 0.98560028 * day
    val centre = 1.9148 * sin(rad(anomaly)) + 0.02 * sin(rad(2 * anomaly))
    val longitude = rad(anomaly + centre + 180 + 102.9372)
    val noon = day + 0.0053 * sin(rad(anomaly)) - 0.0069 * sin(2 * longitude)
    val tilt = asin(sin(longitude) * sin(rad(23.4397)))
    val half = acos((sin(rad(-0.833)) - sin(latitude) * sin(tilt)) / (cos(latitude) * cos(tilt))) / (2 * PI)
    fun seconds(days: Double) = ((days + 10957.5) * 86400).roundToLong()
    return Daylight(seconds(noon - half), seconds(noon + half))
}
