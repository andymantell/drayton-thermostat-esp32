package io.github.andymantell.thermostat.ui

import io.github.andymantell.thermostat.data.FloorState
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.logic.nextBedtime
import io.github.andymantell.thermostat.logic.nextChange
import io.github.andymantell.thermostat.logic.targetAt
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Settings
import io.github.andymantell.thermostat.model.Source

const val OFFLINE_AFTER = 15 * 60L

/** Everything the screens say about one floor, worked out in one place. */
class FloorView(val floor: Floor, val state: FloorState, house: HouseState) {
    private val now = house.now
    private val phoneOffline = house.phoneOffline
    private val status = state.status?.status
    val lastSeen: Long? = state.status?.lastSeen

    /** Null until the settings have been read once. */
    val settings: Settings? = state.settings
    val heatingOn: Boolean = settings?.heatingOn ?: false

    /** Switched off here, but the thermostat hasn't said that it knows. */
    val offUnconfirmed: Boolean = settings != null && !heatingOn && state.shadow?.reported?.heatingOn != false

    val offline: Boolean = !phoneOffline && lastSeen != null && now - lastSeen > OFFLINE_AFTER
    val stale: Boolean = offline || phoneOffline
    val sensorFault: Boolean = status?.error == "sensor"
    val timeUnknown: Boolean = status?.source == Source.Fallback && !offline
    val temp: Int? = status?.temp
    val humidity: Int? = status?.humidity
    val calling: Boolean = status?.calling == true && !stale

    val target = when {
        settings == null -> null
        !heatingOn -> settings.targetAt(now)
        sensorFault -> settings.targetAt(now).copy(source = Source.Fault, temp = null)
        timeUnknown -> settings.targetAt(now).copy(source = Source.Fallback, temp = settings.fallback)
        else -> settings.targetAt(now)
    }

    val override: Override? = settings?.activeOverride(now)?.takeIf { heatingOn }
    val away: Boolean = settings?.activeAway(now) != null && heatingOn

    /** Whether the temperature can be changed from here. */
    val canChange: Boolean = settings != null && heatingOn && !phoneOffline && !sensorFault && !timeUnknown

    /** Why the desired temperature is what it is, unless it simply comes from the schedule or this app. */
    val reason: String?
        get() = when (target?.source) {
            null -> "Waiting for settings"
            Source.Off -> if (offUnconfirmed) "Turning off" else "Heating off"
            Source.Fault -> "No heating"
            Source.Fallback -> "Holding ${degrees(target.temp!!)}"
            Source.Away -> "Away"
            Source.Override -> "Set on the thermostat".takeIf { override?.by == Override.DEVICE }
            Source.Schedule, Source.Waiting -> null
        }

    val detail: String
        get() = when (target?.source) {
            null -> ""
            Source.Off -> if (offUnconfirmed) "Not confirmed yet" else "Monitoring only"
            Source.Fault -> "Sensor fault"
            Source.Fallback -> "Until it knows the time"
            Source.Override, Source.Away -> untilText(target.until!!)
            else -> settings!!.nextChange(now).let { "Then ${degrees(it.entry.temp)} at ${whenText(it.at, now)}" }
        }

    val activity: String
        get() = when {
            phoneOffline -> "Not updating"
            offline -> "Offline"
            status == null -> "Waiting"
            sensorFault -> "Fault"
            calling -> "Asking for heat"
            !heatingOn -> if (offUnconfirmed) "May still heat" else "Monitoring"
            else -> "Not heating"
        }

    fun untilText(until: Long): String =
        if (settings?.nextBedtime(now) == until && target?.source == Source.Override) {
            "Until bedtime, ${whenText(until, now)}"
        } else {
            "Until ${whenText(until, now)}"
        }
}
