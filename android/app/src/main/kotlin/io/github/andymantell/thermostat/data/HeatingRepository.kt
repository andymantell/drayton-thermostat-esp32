package io.github.andymantell.thermostat.data

import io.github.andymantell.thermostat.model.Away
import io.github.andymantell.thermostat.model.Change
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.History
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Settings
import io.github.andymantell.thermostat.model.SettingsShadow
import io.github.andymantell.thermostat.model.StatusShadow
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class Outcome { Sent, Conflict, Offline, Refused }

data class FloorState(
    val shadow: SettingsShadow? = null,
    val status: StatusShadow? = null,
    val history: History? = null,
    /** Changes made in this app that AWS hasn't accepted yet. */
    val sending: List<Change> = emptyList(),
) {
    /** What the app has asked for, including anything still on its way. */
    val settings: Settings? get() = shadow?.let { sending.fold(it.desired) { s, change -> change.applyTo(s) } }

    /** True once the thermostat reports that it is running these settings. */
    val confirmed: Boolean get() = shadow != null && sending.isEmpty() && shadow.reported == shadow.desired
}

data class HouseState(
    val now: Long,
    val floors: Map<Floor, FloorState> = Floor.entries.associateWith { FloorState() },
    /** When the app last heard from AWS, or null if it hasn't yet. */
    val updated: Long? = null,
    val phoneOffline: Boolean = false,
    /** AWS answered with something this version of the app can't read. */
    val unreadable: Boolean = false,
) {
    fun floor(floor: Floor): FloorState = floors.getValue(floor)
}

class HeatingRepository(val backend: HeatingBackend, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(HouseState(backend.now()))
    val state: StateFlow<HouseState> = _state.asStateFlow()

    private val writing = Floor.entries.associateWith { Mutex() }

    // Button presses that haven't been sent yet. Only touched on the main thread.
    private val nudging = mutableMapOf<Floor, Job>()
    private val waiting = mutableMapOf<Floor, Change>()

    private fun updateFloor(floor: Floor, change: (FloorState) -> FloorState) =
        _state.update { it.copy(floors = it.floors + (floor to change(it.floor(floor)))) }

    fun tick() = _state.update { it.copy(now = backend.now()) }

    suspend fun refresh(withHistory: Boolean) {
        try {
            for (floor in Floor.entries) {
                // A write in progress refreshes the settings itself.
                val mutex = writing.getValue(floor)
                if (mutex.tryLock()) {
                    try {
                        val shadow = backend.settings(floor)
                        updateFloor(floor) { it.copy(shadow = shadow) }
                    } finally {
                        mutex.unlock()
                    }
                }
                val status = backend.status(floor)
                updateFloor(floor) { it.copy(status = status) }
                if (withHistory) {
                    val history = backend.history(floor)
                    updateFloor(floor) { it.copy(history = history) }
                }
            }
            _state.update { it.copy(now = backend.now(), updated = backend.now(), phoneOffline = false, unreadable = false) }
        } catch (_: IOException) {
            _state.update { it.copy(now = backend.now(), phoneOffline = true) }
        } catch (_: IllegalArgumentException) {
            _state.update { it.copy(now = backend.now(), unreadable = true) }
        } catch (_: NoSuchElementException) {
            _state.update { it.copy(now = backend.now(), unreadable = true) }
        }
    }

    /**
     * Sends a change that was made while looking at [seen]. If anything other than the override
     * has changed since, nothing is sent and the answer is [Outcome.Conflict]. A null [seen]
     * sends it regardless.
     */
    fun send(floor: Floor, change: Change, seen: Settings?): Deferred<Outcome> {
        updateFloor(floor) { it.copy(sending = it.sending + change) }
        return scope.async { write(floor, change) { seen == null || sameExceptOverride(seen, it) } }
    }

    private suspend fun write(floor: Floor, change: Change, allowed: (Settings) -> Boolean): Outcome =
        writing.getValue(floor).withLock {
            var latest: SettingsShadow? = null
            val outcome = try {
                attempt(floor, change, allowed) { latest = it }
            } catch (_: IOException) {
                Outcome.Offline
            }
            // Together, so that the old value never flashes up in between.
            updateFloor(floor) {
                val i = it.sending.indexOfFirst { sent -> sent === change }
                it.copy(
                    shadow = latest ?: it.shadow,
                    sending = if (i < 0) it.sending else it.sending.filterIndexed { j, _ -> j != i },
                )
            }
            if (outcome == Outcome.Offline) _state.update { it.copy(phoneOffline = true) }
            outcome
        }

    private suspend fun attempt(
        floor: Floor,
        change: Change,
        allowed: (Settings) -> Boolean,
        read: (SettingsShadow) -> Unit,
    ): Outcome {
        repeat(4) {
            val shadow = backend.settings(floor) ?: return Outcome.Refused
            read(shadow)
            if (!allowed(shadow.desired)) return Outcome.Conflict
            if (change.applyTo(shadow.desired).problem() != null) return Outcome.Refused
            try {
                read(backend.update(floor, change, shadow.version))
                return Outcome.Sent
            } catch (_: VersionConflict) {
                // Someone else wrote in between, so look again at what they changed.
            }
        }
        return Outcome.Conflict
    }

    private fun sameExceptOverride(a: Settings, b: Settings) = a == b.copy(override = a.override)

    /** Shows an override straight away, but waits for the button presses to stop before sending it. */
    fun nudge(floor: Floor, override: Override, seen: Settings, done: (Outcome) -> Unit) {
        val change = Change(override = override)
        nudging.remove(floor)?.cancel()
        val replaced = waiting.put(floor, change)
        updateFloor(floor) { it.copy(sending = it.sending.filterNot { c -> c === replaced } + change) }
        nudging[floor] = scope.launch {
            delay(600)
            waiting.remove(floor)
            nudging.remove(floor)
            done(write(floor, change) { sameExceptOverride(seen, it) })
        }
    }

    /**
     * Cancels an override from a notification. [setAt] says which one, so that a newer one set
     * since then is left alone.
     */
    suspend fun cancelOverride(floor: Floor, setAt: Long): Outcome = write(
        floor,
        Change(override = Override(160, 0, backend.now(), Override.APP)),
    ) { it.override.setAt == setAt }

    /** Writes to both floors, trying again until both have been accepted. */
    fun sendToHouse(change: (Settings) -> Change) {
        house?.cancel()
        house = scope.launch {
            for (floor in Floor.entries) launch {
                while (true) {
                    // Nothing has been read yet if this came from a notification.
                    if (state.value.floor(floor).settings == null) refresh(withHistory = false)
                    val settings = state.value.floor(floor).settings
                    if (settings != null && send(floor, change(settings), seen = null).await() != Outcome.Offline) break
                    delay(5000)
                }
            }
        }
    }

    private var house: Job? = null

    fun setHeating(on: Boolean) = sendToHouse {
        Change(
            heatingOn = on,
            override = it.override.copy(until = 0, setAt = backend.now(), by = Override.APP),
            away = it.away.copy(until = 0),
        )
    }

    fun startAway(target: Int, until: Long) = sendToHouse {
        Change(
            override = it.override.copy(until = 0, setAt = backend.now(), by = Override.APP),
            away = Away(target, until),
        )
    }

    fun endAway() = sendToHouse { Change(away = it.away.copy(until = 0)) }
}
