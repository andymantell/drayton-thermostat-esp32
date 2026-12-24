package io.github.andymantell.thermostat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.logic.changedDates
import io.github.andymantell.thermostat.logic.epoch
import io.github.andymantell.thermostat.logic.nextBedtime
import io.github.andymantell.thermostat.logic.nextChange
import io.github.andymantell.thermostat.logic.ukDate
import io.github.andymantell.thermostat.logic.ukTime
import io.github.andymantell.thermostat.model.Source

@Composable
fun FloorScreen(model: AppViewModel, house: HouseState, view: FloorView, screen: Screen.OneFloor) {
    val floor = view.floor
    Header(floor.label)
    Segments(FloorTab.entries, screen.tab, { it.label }) { model.go(Screen.OneFloor(floor, it)) }
    AnimatedContent(
        screen.tab, Modifier.fillMaxSize(), label = "tab", contentAlignment = Alignment.TopCenter,
        transitionSpec = {
            val side = if (targetState > initialState) 1 else -1
            (slideInHorizontally { side * it / 8 } + fadeIn(tween(200, 60))) togetherWith fadeOut(tween(90))
        },
    ) { tab ->
        when (tab) {
            FloorTab.Now -> NowTab(model, house, view, screen.showGraph)
            FloorTab.Week -> WeekTab(model, house, view)
            FloorTab.Thermostat -> ThermostatTab(model, house, view)
        }
    }
}

@Composable
private fun NowTab(model: AppViewModel, house: HouseState, view: FloorView, showGraph: Boolean) {
    val scroll = rememberScrollState()
    var graphAt by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(showGraph, graphAt != null) { if (showGraph) graphAt?.let { scroll.scrollTo(it) } }

    Column(Modifier.scrolls(scroll).padding(bottom = 24.dp)) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            HouseNotes(house, listOf(view))
            Hero(model, view)
        }
        Column(Modifier.onGloballyPositioned { graphAt = it.positionInParent().y.toInt() }) { GraphSection(view, house.now, model) }
        Column(Modifier.padding(horizontal = 16.dp)) {
            val dates = view.settings?.changedDates(ukDate(house.now)).orEmpty()
            for (date in dates) {
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${dateText(date)} has a one-off change", fontWeight = FontWeight.SemiBold)
                        Small("The next ${dayName(date.dayIndex)} goes back to normal")
                    }
                    PlainButton("Remove", enabled = !house.phoneOffline) { model.removeDate(view.floor, date) }
                }
                Line()
            }
            if (view.override != null && view.canChange) KeepUntil(model, house, view)
        }
    }
}

@Composable
private fun Hero(model: AppViewModel, view: FloorView) {
    val fill by animateColorAsState(if (view.calling) palette.hot else palette.cool, label = "floor")
    val name = view.floor.label
    CompositionLocalProvider(LocalContentColor provides if (view.calling) Color.White else palette.ink) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(fill).padding(horizontal = 18.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val reading = view.temp?.let { (if (view.stale) "Last reading " else "Now ") + exactDegrees(it) } ?: "No reading"
            if (!view.heatingOn) {
                Text(if (view.stale) "Last reading" else "Now")
                Big(view.temp?.let(::exactDegrees) ?: "--")
                Humidity(view.humidity)
                return@Column
            }
            Text("$reading · ${view.activity}", textAlign = TextAlign.Center)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                RoundButton(Icons.Minus, "$name cooler", 60.dp, view.canChange, view.calling) { model.nudge(view.floor, -5) }
                Rolling(view.target?.temp, Modifier.weight(1f).padding(horizontal = 8.dp)) { Big(it) }
                RoundButton(Icons.Plus, "$name warmer", 60.dp, view.canChange, view.calling) { model.nudge(view.floor, 5) }
            }
            Text(
                when (view.target?.source) {
                    Source.Schedule -> "From the schedule"
                    Source.Override -> view.detail
                    Source.Away -> "Away. ${view.detail}"
                    Source.Fallback -> "Fallback temperature"
                    else -> "Not heating"
                },
                textAlign = TextAlign.Center,
            )
            SyncLine(view)
        }
    }
}

@Composable
private fun Big(text: String, modifier: Modifier = Modifier) =
    Fitted(text, 68, modifier)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeepUntil(model: AppViewModel, house: HouseState, view: FloorView) {
    val override = view.override ?: return
    val settings = view.settings ?: return
    val now = house.now
    var picking by remember { mutableStateOf(false) }
    val bedtime = settings.nextBedtime(now)
    val next = settings.nextChange(now).at
    val choices = buildList {
        if (bedtime != null) add("Bedtime, ${whenText(bedtime, now)}" to bedtime)
        if (next != bedtime) add(whenText(next, now) to next)
    }
    Section("Keep this until")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, until) in choices) Choice(label, override.until == until) { model.keepUntil(view.floor, until) }
        Choice("1 hour", false) { model.keepUntil(view.floor, now + 3600) }
        Choice("3 hours", false) { model.keepUntil(view.floor, now + 3 * 3600) }
        val other = choices.none { it.second == override.until }
        Choice(if (other) whenText(override.until, now) else "Pick a time", other) { picking = true }
    }
    SoftButton(if (view.away) "Back to Away" else "Back to schedule", Modifier.fillMaxWidth().padding(top = 14.dp)) {
        model.cancelOverride(view.floor)
    }
    if (picking) {
        val at = ukTime(override.until)
        TimeDialog("Keep until", at.hour * 60 + at.minute, "A time earlier than now means tomorrow.", { picking = false }) { minute ->
            val today = epoch(ukDate(now), minute)
            model.keepUntil(view.floor, if (today > now) today else epoch(ukDate(now).plusDays(1), minute))
        }
    }
}

@Composable
private fun ThermostatTab(model: AppViewModel, house: HouseState, view: FloorView) {
    val status = view.state.status?.status
    Column(Modifier.scrolls(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        HouseNotes(house, listOf(view))
        Section("${view.floor.label} thermostat", Modifier.padding(bottom = 8.dp))
        Fact("Last seen", view.lastSeen?.let { agoText(it, house.now) } ?.replaceFirstChar(Char::uppercase) ?: "Never")
        Fact("Temperature", view.temp?.let(::exactDegrees) ?: "No reading")
        Fact("Humidity") { Humidity(view.humidity, short = true) }
        Fact("Wi-Fi signal", when (val r = status?.rssi ?: 0) {
            0 -> "Unknown"
            in -65..-1 -> "Good"
            in -75..-66 -> "Fair"
            else -> "Weak, $r dBm"
        })
        Fact("Running for", status?.let { durationText(it.uptime) } ?: "Unknown")
        Fact("Settings", if (view.state.confirmed) "Up to date" else "Waiting to be confirmed")
        Fact("Software", status?.firmware ?: "Unknown")
        val settings = view.settings
        if (settings != null && view.heatingOn) {
            Section("Fallback temperature")
            Small("Held when the thermostat doesn't know the time, such as after a power cut with no internet.")
            Stepper(settings.fallback, "fallback", !house.phoneOffline) { model.setFallback(view.floor, it) }
            Box { SyncLine(view) }
        }
    }
}
