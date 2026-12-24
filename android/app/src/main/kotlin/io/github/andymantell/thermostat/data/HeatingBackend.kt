package io.github.andymantell.thermostat.data

import io.github.andymantell.thermostat.model.Change
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.History
import io.github.andymantell.thermostat.model.SettingsShadow
import io.github.andymantell.thermostat.model.StatusShadow
import java.io.IOException
import kotlinx.coroutines.flow.Flow

/** AWS refused a write because the settings had changed since they were read. */
class VersionConflict : Exception()

/**
 * Where settings and readings come from. [SimulatedHouse] is the only one so far. The AWS
 * version will sign in with Cognito and read and write the shadows over HTTPS.
 *
 * Any call can throw [IOException] when there is no connection. The shadows are null until the
 * app or the thermostat has written them for the first time.
 */
interface HeatingBackend {
    /** True if the data is made up. The app says so, and shows controls for trying situations. */
    val isDemo: Boolean

    /** The time to work from, in epoch seconds. */
    fun now(): Long

    suspend fun settings(floor: Floor): SettingsShadow?

    /** Writes the changed parts, but only if [version] is still the latest. */
    suspend fun update(floor: Floor, change: Change, version: Long): SettingsShadow

    suspend fun status(floor: Floor): StatusShadow?

    suspend fun history(floor: Floor): History?

    /** Messages that arrive even when the app isn't open. These will come from Firebase. */
    val pushes: Flow<Push>
}

/**
 * What a push message says. The app builds the notification itself. These carry the same facts
 * as the messages listed in infra/README.md.
 */
sealed interface Push {
    val floor: Floor

    data class OverrideSet(
        override val floor: Floor,
        val target: Int,
        val until: Long,
        val setAt: Long,
        val onThermostat: Boolean,
    ) : Push

    data class OverrideCleared(override val floor: Floor, val setAt: Long) : Push

    data class Cold(override val floor: Floor, val temp: Int) : Push
    data class ColdCleared(override val floor: Floor) : Push

    data class SensorFailed(override val floor: Floor, val heatingOn: Boolean) : Push
    data class SensorRecovered(override val floor: Floor) : Push

    data class Offline(
        override val floor: Floor,
        val since: Long,
        val heatingOn: Boolean,
        /** Switched off in the app, but the thermostat never confirmed it. */
        val offUnconfirmed: Boolean,
    ) : Push
    data class Online(override val floor: Floor) : Push
}
