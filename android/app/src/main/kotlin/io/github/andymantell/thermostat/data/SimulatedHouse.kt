package io.github.andymantell.thermostat.data

import io.github.andymantell.thermostat.logic.overrideEnd
import io.github.andymantell.thermostat.logic.targetAt
import io.github.andymantell.thermostat.logic.ukTime
import io.github.andymantell.thermostat.model.Away
import io.github.andymantell.thermostat.model.Change
import io.github.andymantell.thermostat.model.Day
import io.github.andymantell.thermostat.model.Entry
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.History
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Reading
import io.github.andymantell.thermostat.model.Settings
import io.github.andymantell.thermostat.model.SettingsShadow
import io.github.andymantell.thermostat.model.ShadowJson
import io.github.andymantell.thermostat.model.Source
import io.github.andymantell.thermostat.model.Status
import io.github.andymantell.thermostat.model.StatusShadow
import java.io.IOException
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Things to try in the demo. */
enum class Situation(val label: String, val detail: String) {
    TurnedUp("Turn downstairs up on the thermostat", "To 22°, as if someone pressed its buttons"),
    Offline("Downstairs thermostat offline", "Last seen 47 minutes ago"),
    SensorFault("Downstairs sensor fault", "It can't read the temperature"),
    TimeUnknown("Power cut, time unknown", "Both floors hold their fallback temperature"),
    PhoneOffline("Phone has no internet", "The app shows the last readings"),
    Damp("Damp air", "Damp upstairs, badly damp downstairs"),
    Cold("Heating off and upstairs cold", "Upstairs is below 10°"),
    EditedElsewhere("Schedule edited on the other phone", "Changes Friday downstairs. Start an edit first to see a clash"),
}

/**
 * Two made-up thermostats and the AWS shadows between them and the app. The shadows are held as
 * the real JSON, and the thermostats follow the rules in docs/aws-link-design.md.
 */
class SimulatedHouse(
    private val realClock: () -> Long = { System.currentTimeMillis() },
    /** Saves the settings between runs. */
    private val store: Store = Store.None,
) : HeatingBackend {
    interface Store {
        fun load(floor: Floor): String?
        fun save(floor: Floor, settings: String)

        object None : Store {
            override fun load(floor: Floor): String? = null
            override fun save(floor: Floor, settings: String) = Unit
        }
    }

    private class Thermostat(
        val floor: Floor,
        var desired: JsonObject,
        var temp: Double,
        val outside: Double,
        val rssi: Int,
    ) {
        var version = 1L
        var reported = desired
            set(value) {
                field = value
                running = ShadowJson.settings(value)
            }

        /** The same as [reported], decoded. */
        var running = ShadowJson.settings(desired)
            private set
        var changedAt = 0L // Real milliseconds, so that a change takes a moment to arrive.
        var heating = false
        var target: Int? = null
        var simulatedTo = 0L
        var bootedAt = 0L
        var online = true
        var lastSeen = 0L
        var sensorOk = true
        var clockOk = true
        var damp = 0.0
        var coldSince: Long? = null
        var cold = 0
        val readings = ArrayDeque<Reading>()
        var uploaded = emptyList<Reading>()
        var status: JsonObject? = null
        var toldOffline = false
    }

    override val isDemo = true
    private var skipped = 0L
    private var phoneOnline = true
    private val lock = Any()

    private val _pushes = MutableSharedFlow<Push>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val pushes = _pushes

    private var settingUp = false
    private var house = create(saved = true)

    override fun now(): Long = realClock() / 1000 + skipped

    /** Keeps the thermostats running while the app is in the background. */
    fun start(scope: CoroutineScope) = scope.launch {
        while (isActive) {
            synchronized(lock) { catchUp() }
            delay(1000)
        }
    }

    // The app's side

    private fun <T> request(block: () -> T): T = synchronized(lock) {
        if (!phoneOnline) throw IOException("No connection")
        catchUp()
        block()
    }

    private fun shadow(t: Thermostat) =
        SettingsShadow(ShadowJson.settings(t.desired), ShadowJson.settings(t.reported), t.version)

    override suspend fun settings(floor: Floor) = request { shadow(house.getValue(floor)) }

    override suspend fun update(floor: Floor, change: Change, version: Long) = request {
        val t = house.getValue(floor)
        if (version != t.version) throw VersionConflict()
        write(t, change)
        shadow(t)
    }

    override suspend fun status(floor: Floor) = request {
        val t = house.getValue(floor)
        t.status?.let { StatusShadow(ShadowJson.status(it), t.lastSeen) }
    }

    override suspend fun history(floor: Floor) = request {
        ShadowJson.history(ShadowJson.encode(History(STEP, house.getValue(floor).uploaded)))
    }

    private fun write(t: Thermostat, change: Change) {
        // Like a real shadow, objects are merged and arrays are replaced.
        t.desired = JsonObject(t.desired + ShadowJson.encode(change).mapValues { (key, value) ->
            val old = t.desired[key]
            if (old is JsonObject && value is JsonObject) JsonObject(old + value) else value
        })
        t.version++
        t.changedAt = realClock()
        store.save(t.floor, t.desired.toString())
    }

    // The thermostats' side

    private fun catchUp() {
        for (t in house.values) {
            while (t.simulatedTo + 60 <= now()) minute(t, t.simulatedTo + 60)
            if (t.online && t.desired != t.reported && realClock() - t.changedAt >= DELIVERY_MS) {
                apply(t, t.desired)
                report(t)
            }
            if (!t.online && !t.toldOffline && now() - t.lastSeen >= OFFLINE_WARNING) {
                t.toldOffline = true
                val wanted = ShadowJson.settings(t.desired)
                push(Push.Offline(t.floor, t.lastSeen, wanted.heatingOn, !wanted.heatingOn && t.running.heatingOn))
            }
        }
    }

    private fun apply(t: Thermostat, settings: JsonObject) {
        val before = t.running
        val after = ShadowJson.settings(settings)
        if (after.problem() != null) return
        t.reported = settings
        val now = now()
        val override = after.activeOverride(now)
        if (override != null && (override != before.activeOverride(now))) {
            push(
                Push.OverrideSet(
                    t.floor, override.target, override.until, override.setAt,
                    override.by == Override.DEVICE,
                ),
            )
        } else if (override == null && before.activeOverride(now) != null) {
            push(Push.OverrideCleared(t.floor, after.override.setAt))
        }
        if (after.heatingOn) clearCold(t)
    }

    private fun clearCold(t: Thermostat) {
        t.coldSince = null
        if (t.cold > 0) {
            t.cold = 0
            push(Push.ColdCleared(t.floor))
        }
    }

    private fun decide(t: Thermostat, now: Long): Pair<Source, Int?> {
        val s = t.running
        if (!s.heatingOn) return Source.Off to null
        if (!t.sensorOk) return Source.Fault to null
        if (!t.clockOk) return Source.Fallback to s.fallback
        return s.targetAt(now).let { it.source to it.temp }
    }

    private fun minute(t: Thermostat, now: Long) {
        // Creating the history covers days at once, so it looks at the schedule less often.
        if (!settingUp || now % 300 == 0L) t.target = decide(t, now).second
        val target = t.target
        t.heating = target != null && callsForHeat(t, target)
        t.temp += if (t.heating) 0.025 else -(t.temp - t.outside) * 0.0011
        t.simulatedTo = now
        if (now % STEP == 0L) {
            t.readings += if (t.sensorOk) {
                Reading(now, tenths(t.temp + sin(now / 2800.0) * 0.05), humidity(t, now))
            } else {
                Reading(now, null, null)
            }
            while (t.readings.size > KEPT) t.readings.removeFirst()
        }
        val s = t.running
        if (!s.heatingOn && t.sensorOk && t.temp < 10.0) {
            val since = t.coldSince ?: now.also { t.coldSince = it }
            val due = if (now - since < 600) 0 else 1 + ((now - since - 600) / 86_400).toInt()
            if (due > t.cold) {
                t.cold = due
                if (t.online) push(Push.Cold(t.floor, tenths(t.temp)))
            }
        } else if (t.temp >= 10.5) {
            clearCold(t)
        } else if (t.cold == 0) {
            t.coldSince = null
        }
        if (t.online && !settingUp) report(t)
    }

    private fun report(t: Thermostat) {
        val now = now()
        val (source, target) = decide(t, now)
        val temp = if (t.sensorOk) tenths(t.temp) else null
        t.lastSeen = t.simulatedTo
        t.status = ShadowJson.encode(
            Status(
                temp = temp,
                humidity = if (t.sensorOk) humidity(t, t.simulatedTo) else null,
                target = target,
                source = source,
                calling = target != null && callsForHeat(t, target),
                error = if (t.sensorOk) "" else "sensor",
                cold = t.cold,
                uptime = now - t.bootedAt,
                rssi = t.rssi,
                firmware = "demo",
            ),
        )
        t.uploaded = t.readings.toList()
    }

    /** Heats up to the target, then lets the room cool a little before starting again. */
    private fun callsForHeat(t: Thermostat, target: Int) = tenths(t.temp) < if (t.heating) target else target - 2

    private fun humidity(t: Thermostat, now: Long): Int {
        val minute = ukTime(now).let { it.hour * 60 + it.minute }
        fun bump(centre: Int, width: Int, height: Int): Double {
            val x = (minute - centre) / width.toDouble()
            return height * exp(-x * x)
        }
        val value = if (t.floor == Floor.Upstairs) {
            53 + bump(430, 45, 17) + bump(1330, 40, 9) + sin(now / 12600.0) * 2
        } else {
            49 + bump(1120, 70, 7) + bump(480, 40, 6) + sin(now / 15600.0) * 2
        }
        return (value + t.damp).roundToInt().coerceAtMost(88)
    }

    private fun push(push: Push) {
        if (!settingUp) _pushes.tryEmit(push)
    }

    // The demo's controls

    fun skipHour() = synchronized(lock) {
        val before = now()
        skipped += 3600
        catchUp()
        // Real notifications remove themselves at the end time, but the phone's clock hasn't skipped.
        for (t in house.values) t.running.override.let {
            if (it.until in before + 1..now()) push(Push.OverrideCleared(t.floor, it.setAt))
        }
    }

    /** Puts right whatever [play] set up, but keeps any settings changed since. */
    fun backToNormal() = synchronized(lock) {
        phoneOnline = true
        for (t in house.values) {
            if (!t.sensorOk) push(Push.SensorRecovered(t.floor))
            if (t.toldOffline) push(Push.Online(t.floor))
            t.sensorOk = true
            t.clockOk = true
            t.online = true
            t.toldOffline = false
            t.damp = 0.0
            report(t)
        }
        catchUp()
    }

    /** Starts again from the original schedules and today's real time. */
    fun reset() = synchronized(lock) {
        skipped = 0
        phoneOnline = true
        house = create(saved = false)
    }

    fun play(situation: Situation): Unit = synchronized(lock) {
        backToNormal()
        val up = house.getValue(Floor.Upstairs)
        val down = house.getValue(Floor.Downstairs)
        val now = now()
        when (situation) {
            Situation.TurnedUp -> {
                for (t in house.values) if (!t.running.heatingOn) {
                    write(t, Change(heatingOn = true))
                    apply(t, t.desired)
                    report(t)
                }
                val end = ShadowJson.settings(down.desired).overrideEnd(now)
                write(down, Change(override = Override(220, end, now, Override.DEVICE)))
                apply(down, down.desired)
                report(down)
            }
            Situation.Offline -> {
                down.online = false
                down.lastSeen = now - 47 * 60
                down.uploaded = down.readings.filter { it.time <= down.lastSeen }
            }
            Situation.SensorFault -> {
                down.sensorOk = false
                push(Push.SensorFailed(down.floor, down.running.heatingOn))
                report(down)
            }
            Situation.TimeUnknown -> for (t in house.values) {
                t.clockOk = false
                t.bootedAt = now - 240
                report(t)
            }
            Situation.PhoneOffline -> phoneOnline = false
            Situation.Damp -> for (t in house.values) {
                val extra = (if (t === up) 66 else 76) - humidity(t, now).toDouble()
                t.damp = extra
                rewrite(t) { i, r ->
                    r.copy(humidity = r.humidity?.let { (it + extra * (0.35 + i / 200.0).coerceAtMost(1.0)).roundToInt().coerceIn(20, 88) })
                }
                report(t)
            }
            Situation.Cold -> for (t in house.values) {
                write(t, Change(heatingOn = false, override = NO_OVERRIDE.copy(setAt = now), away = NO_AWAY))
                apply(t, t.desired)
                if (t === up) {
                    t.temp = 9.6
                    t.coldSince = now - 600
                    t.cold = 1
                    val n = t.readings.size
                    rewrite(t) { i, r -> r.copy(temp = tenths(13.4 - 3.8 * i / n)) }
                    push(Push.Cold(t.floor, 96))
                }
                report(t)
            }
            Situation.EditedElsewhere -> {
                val week = ShadowJson.settings(down.desired).week.toMutableList()
                week[4] = if (week[4] == OTHER_FRIDAY) DOWN_FRIDAY else OTHER_FRIDAY
                write(down, Change(week = week))
            }
        }
    }

    private fun rewrite(t: Thermostat, change: (Int, Reading) -> Reading) {
        val changed = t.readings.mapIndexed(change)
        t.readings.clear()
        t.readings += changed
    }

    private fun create(saved: Boolean): Map<Floor, Thermostat> {
        settingUp = true
        val now = now()
        return Floor.entries.associateWith { floor ->
            val first = if (floor == Floor.Upstairs) UPSTAIRS else DOWNSTAIRS
            val settings = store.load(floor)?.takeIf { saved }
                ?.let { runCatching { Json.parseToJsonElement(it).jsonObject.also(ShadowJson::settings) }.getOrNull() }
                ?: ShadowJson.encode(first)
            store.save(floor, settings.toString())
            // Living through the last few days gives a history that matches the schedule.
            val past = ShadowJson.settings(settings).copy(override = NO_OVERRIDE, away = NO_AWAY)
            Thermostat(
                floor, ShadowJson.encode(past), temp = 17.0,
                outside = if (floor == Floor.Upstairs) 11.0 else 12.0,
                rssi = if (floor == Floor.Upstairs) -68 else -61,
            ).also { t ->
                t.simulatedTo = (now - 60 * 3600) / STEP * STEP
                t.bootedAt = now - 6 * 86_400
                while (t.simulatedTo + 60 <= now) minute(t, t.simulatedTo + 60)
                t.desired = settings
                t.reported = settings
                t.lastSeen = now
                report(t)
            }
        }.also { settingUp = false }
    }

    companion object {
        private const val STEP = 600L
        private const val KEPT = 288
        private const val DELIVERY_MS = 1500L
        private const val OFFLINE_WARNING = 6 * 3600L

        private val NO_OVERRIDE = Override(160, 0, 0, Override.APP)
        private val NO_AWAY = Away(150, 0)

        private fun tenths(temp: Double) = (temp * 10).roundToInt()

        private fun day(vararg entries: Pair<String, Int>): Day = entries.mapIndexed { i, (time, temp) ->
            val (h, m) = time.split(":").map(String::toInt)
            Entry(h * 60 + m, temp, bed = i == entries.lastIndex)
        }

        private val DOWN_WORKDAY = day("06:30" to 200, "08:30" to 170, "17:00" to 205, "22:30" to 160)
        private val DOWN_FRIDAY = day("06:30" to 200, "08:30" to 170, "17:00" to 205, "23:00" to 160)
        private val OTHER_FRIDAY = day("07:00" to 200, "23:30" to 160)
        private val DOWNSTAIRS = Settings(
            heatingOn = true,
            fallback = 160,
            week = List(4) { DOWN_WORKDAY } + listOf(
                DOWN_FRIDAY,
                day("08:00" to 200, "23:00" to 160),
                day("08:00" to 200, "22:30" to 160),
            ),
        )

        private val UP_WORKDAY = day("06:30" to 190, "08:30" to 160, "21:00" to 185, "22:45" to 160)
        private val UPSTAIRS = Settings(
            heatingOn = true,
            fallback = 160,
            week = List(5) { UP_WORKDAY } + listOf(
                day("08:00" to 190, "10:30" to 160, "21:00" to 185, "23:15" to 160),
                day("08:00" to 190, "10:30" to 160, "21:00" to 185, "22:45" to 160),
            ),
        )
    }
}
