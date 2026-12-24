package io.github.andymantell.thermostat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.andymantell.thermostat.data.HeatingRepository
import io.github.andymantell.thermostat.data.Outcome
import io.github.andymantell.thermostat.data.SimulatedHouse
import io.github.andymantell.thermostat.data.Situation
import io.github.andymantell.thermostat.logic.GraphEdit
import io.github.andymantell.thermostat.logic.Point
import io.github.andymantell.thermostat.logic.epoch
import io.github.andymantell.thermostat.logic.overrideEnd
import io.github.andymantell.thermostat.logic.targetAt
import io.github.andymantell.thermostat.logic.ukDate
import io.github.andymantell.thermostat.logic.ukTime
import io.github.andymantell.thermostat.logic.withoutExpired
import io.github.andymantell.thermostat.model.Change
import io.github.andymantell.thermostat.model.Day
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.MAX_TEMP
import io.github.andymantell.thermostat.model.MIN_TEMP
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Settings
import java.time.LocalDate
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

const val HORIZON = 48 * 3600L

enum class FloorTab(val label: String) { Now("Now"), Week("Week"), Thermostat("Settings") }

sealed interface Screen {
    data object Home : Screen
    data class OneFloor(val floor: Floor, val tab: FloorTab, val showGraph: Boolean = false) : Screen
    data class OneDay(val floor: Floor, val day: Int) : Screen
    data object House : Screen
    data object Demo : Screen
}

class Message(val text: String, val undo: (() -> Unit)? = null)

/** An unsaved weekly schedule, and the settings it started from. */
data class Draft(val seen: Settings, val week: List<Day>)

data class GraphDraft(val floor: Floor, val edit: GraphEdit, val selected: Point?)

class AppViewModel(
    private val repository: HeatingRepository,
    val demo: SimulatedHouse?,
    private val forgetNotifications: () -> Unit = {},
) : ViewModel() {
    val house = repository.state

    var screen: Screen by mutableStateOf(Screen.Home)
        private set
    val drafts = mutableStateMapOf<Floor, Draft>()
    var graph: GraphDraft? by mutableStateOf(null)
        private set

    /** The floor whose schedule was also changed on the other phone. */
    var clash: Floor? by mutableStateOf(null)
        private set

    private val _messages = Channel<Message>(Channel.UNLIMITED)
    val messages = _messages.receiveAsFlow()

    private var quickUntil = 0L

    private val now get() = repository.backend.now()
    private fun settings(floor: Floor): Settings? = house.value.floor(floor).settings

    private fun say(text: String, undo: (() -> Unit)? = null) {
        _messages.trySend(Message(text, undo))
    }

    // Moving around

    fun go(to: Screen) {
        if (to !is Screen.OneFloor || to.tab != FloorTab.Now || to.floor != graph?.floor) graph = null
        screen = to
    }

    fun openFloor(floor: Floor) = go(Screen.OneFloor(floor, FloorTab.Now))

    /** False if there is nowhere to go back to, so the app should close. */
    fun back(): Screen? = when (val s = screen) {
        Screen.Home -> null
        is Screen.OneFloor, Screen.House -> Screen.Home
        is Screen.OneDay -> Screen.OneFloor(s.floor, FloorTab.Week)
        Screen.Demo -> Screen.House
    }

    // Keeping up to date

    /** Runs while the app is on screen. */
    suspend fun poll() {
        var historyAt = 0L
        while (viewModelScope.isActive) {
            val real = System.nanoTime() / 1_000_000_000
            val withHistory = historyAt == 0L || real - historyAt >= 600 || demo != null
            if (withHistory) historyAt = real
            repository.refresh(withHistory)
            val quick = real < quickUntil && house.value.floors.values.any { !it.confirmed }
            delay(if (quick) 2000 else 10_000)
        }
    }

    private fun lookSooner() {
        quickUntil = System.nanoTime() / 1_000_000_000 + 30
        viewModelScope.launch {
            repeat(10) {
                delay(2000)
                repository.refresh(withHistory = false)
                if (house.value.floors.values.all { it.confirmed } || house.value.phoneOffline) return@launch
            }
        }
    }

    private fun report(outcome: Outcome, sent: String?, undo: (() -> Unit)? = null) {
        when (outcome) {
            Outcome.Sent -> {
                lookSooner()
                sent?.let { say(it, undo) }
            }
            Outcome.Conflict -> {
                lookSooner()
                say("Not sent. Someone else has just changed these settings, so check them and try again.")
            }
            Outcome.Offline -> say("Not sent. Your phone has no connection.")
            Outcome.Refused -> say("Not sent. The thermostat wouldn't accept these settings.")
        }
    }

    private fun send(floor: Floor, change: Change, sent: String?, undo: Change? = null) {
        val seen = settings(floor) ?: return
        viewModelScope.launch {
            val outcome = repository.send(floor, change, seen).await()
            report(outcome, sent, undo?.let { { send(floor, it, null) } })
        }
    }

    // Changing the temperature now

    fun nudge(floor: Floor, by: Int) {
        val s = settings(floor) ?: return
        val target = s.targetAt(now)
        val temp = ((target.temp ?: return) + by).coerceIn(MIN_TEMP, MAX_TEMP)
        val until = s.activeOverride(now)?.until ?: s.overrideEnd(now)
        graph = null
        repository.nudge(floor, Override(temp, until, now, Override.APP), s) { report(it, null) }
    }

    fun keepUntil(floor: Floor, until: Long) {
        val o = settings(floor)?.activeOverride(now) ?: return
        send(floor, Change(override = o.copy(until = until, setAt = now, by = Override.APP)), null)
    }

    fun cancelOverride(floor: Floor) {
        val s = settings(floor) ?: return
        val o = s.activeOverride(now) ?: return
        graph = null
        send(
            floor,
            Change(override = o.copy(until = 0, setAt = now, by = Override.APP)),
            if (s.activeAway(now) != null) "Back to Away" else "Back to the schedule",
            undo = Change(override = o.copy(setAt = now + 1, by = Override.APP)),
        )
    }

    fun setFallback(floor: Floor, by: Int) {
        val s = settings(floor) ?: return
        send(floor, Change(fallback = (s.fallback + by).coerceIn(MIN_TEMP, MAX_TEMP)), null)
    }

    // The whole house

    fun setHeating(on: Boolean) {
        graph = null
        repository.setHeating(on)
        lookSooner()
    }

    fun startAway(target: Int, until: Long) {
        graph = null
        repository.startAway(target, until)
        lookSooner()
    }

    fun endAway() {
        repository.endAway()
        lookSooner()
    }

    // The graph

    private fun edit(floor: Floor): GraphEdit? =
        graph?.takeIf { it.floor == floor }?.edit ?: settings(floor)?.let(::GraphEdit)

    private fun show(floor: Floor, edit: GraphEdit, selected: Point?) {
        graph = GraphDraft(floor, edit, selected)
    }

    fun select(floor: Floor, point: Point?) {
        val edit = edit(floor) ?: return
        graph = if (point == null && edit.isEmpty) null else GraphDraft(floor, edit, point)
    }

    /** Makes the running override draggable, and returns the point to drag. */
    fun editOverride(floor: Floor): Point? {
        val edit = edit(floor)?.flatten(now) ?: return null
        val at = edit.flattenedAt ?: return null
        val time = ukTime(at)
        return Point(time.toLocalDate(), time.hour * 60 + time.minute).also { show(floor, edit, it) }
    }

    fun dragTemp(floor: Floor, point: Point, temp: Int) {
        val edit = edit(floor) ?: return
        if (edit.preview.day(point.date).find { it.minute == point.minute }?.temp == temp) return
        show(floor, edit.setTemp(point, temp), point)
    }

    /** Returns where the point ended up, which its neighbours can limit. */
    fun dragTime(floor: Floor, point: Point, minute: Int): Point {
        val before = edit(floor) ?: return point
        val after = before.move(point, minute, now)
        if (after === before) return point
        val old = before.preview.day(point.date).map { it.minute }
        val moved = after.preview.day(point.date).map { it.minute }.first { it !in old }
        return point.copy(minute = moved).also { show(floor, after, it) }
    }

    fun addPoint(floor: Floor, wanted: Long): Long? {
        val edit = edit(floor) ?: return null
        return when (val added = edit.add(wanted, now, now + HORIZON)) {
            is GraphEdit.Added.No -> null.also { say(added.why) }
            is GraphEdit.Added.Ok -> {
                show(floor, added.edit, added.point)
                epoch(added.point.date, added.point.minute)
            }
        }
    }

    fun removePoint(floor: Floor) {
        val g = graph?.takeIf { it.floor == floor } ?: return
        val after = g.edit.remove(g.selected ?: return)
        if (after == null) say("Each day needs at least one point.") else show(floor, after, null)
    }

    fun discardGraph() {
        graph = null
    }

    fun saveGraph(weekly: Boolean) {
        val g = graph ?: return
        val change = if (weekly) g.edit.weeklyChange(now) else g.edit.onceChange(now)
        change.applyTo(g.edit.base).problem()?.let { return say(it) }
        graph = null
        val base = g.edit.base
        val undo = Change(
            week = base.week.takeIf { change.week != null },
            dates = base.dates.takeIf { change.dates != null },
            override = base.override.copy(setAt = now + 1).takeIf { change.override != null },
        )
        viewModelScope.launch {
            // The graph may have been open for a while, so compare its schedule with what it started from.
            val seen = settings(g.floor)?.copy(week = base.week, dates = base.dates) ?: base
            val outcome = repository.send(g.floor, change, seen).await()
            report(outcome, if (weekly) "Weekly schedule sent" else "Sent as a one-off change") {
                send(g.floor, undo, null)
            }
            if (outcome == Outcome.Offline && graph == null) graph = g
        }
    }

    fun removeDate(floor: Floor, date: LocalDate) {
        val dates = settings(floor)?.dates ?: return
        graph = null
        send(floor, Change(dates = (dates - date).withoutExpired(ukDate(now))), "One-off change removed", Change(dates = dates))
    }

    // The weekly schedule

    fun week(floor: Floor): List<Day>? = drafts[floor]?.week ?: settings(floor)?.week

    fun editWeek(floor: Floor, change: (List<Day>) -> List<Day>) {
        val seen = drafts[floor]?.seen ?: settings(floor) ?: return
        val week = change(drafts[floor]?.week ?: seen.week)
        if (week == seen.week) drafts.remove(floor) else drafts[floor] = Draft(seen, week)
    }

    fun editDay(floor: Floor, day: Int, change: (Day) -> Day) =
        editWeek(floor) { week -> week.mapIndexed { i, d -> if (i == day) change(d) else d } }

    fun copyDay(floor: Floor, from: Int, to: Set<Int>) {
        editWeek(floor) { week -> week.mapIndexed { i, d -> if (i in to) week[from] else d } }
        say("Copied. Save when you're ready.")
    }

    fun copyWeek(from: Floor) {
        val week = week(from) ?: return
        editWeek(from.other) { week }
        go(Screen.OneFloor(from.other, FloorTab.Week))
        say(if (from.other in drafts) "Copied. Check it, then save." else "Both floors already match.")
    }

    fun discardWeek(floor: Floor) {
        drafts.remove(floor)
    }

    fun saveWeek(floor: Floor, keepMine: Boolean = false) {
        val draft = drafts[floor] ?: return
        val change = Change(week = draft.week)
        change.applyTo(draft.seen).problem()?.let { return say(it) }
        clash = null
        viewModelScope.launch {
            // Everything else has been on screen since, so only a different week is a clash.
            val seen = settings(floor)?.copy(week = draft.seen.week).takeUnless { keepMine }
            when (val outcome = repository.send(floor, change, seen).await()) {
                Outcome.Conflict -> clash = floor
                Outcome.Sent -> {
                    if (drafts[floor] == draft) drafts.remove(floor)
                    report(outcome, "${floor.label} schedule sent") {
                        send(floor, Change(week = draft.seen.week), null)
                    }
                }
                else -> report(outcome, null)
            }
        }
    }

    fun useTheirs() {
        clash?.let { drafts.remove(it) }
        clash = null
    }

    fun closeClash() {
        clash = null
    }

    // The demo

    private fun refreshNow() = viewModelScope.launch { repository.refresh(withHistory = true) }

    fun play(situation: Situation) {
        demo?.play(situation)
        graph = null
        refreshNow()
        go(Screen.Home)
        if (situation == Situation.EditedElsewhere) say("Friday downstairs has changed.")
    }

    fun backToNormal() {
        demo?.backToNormal()
        refreshNow()
        say("Everything is working again.")
    }

    fun skipHour() {
        demo?.skipHour()
        graph = null
        refreshNow()
    }

    fun resetDemo() {
        demo?.reset()
        forgetNotifications()
        drafts.clear()
        graph = null
        refreshNow()
        say("Started again with the original schedules.")
    }
}
