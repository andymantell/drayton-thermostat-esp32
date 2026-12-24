package io.github.andymantell.thermostat.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.Override
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(model: AppViewModel, house: HouseState, views: Map<Floor, FloorView>) {
    var goingAway by remember { mutableStateOf(false) }
    var turningOn by remember { mutableStateOf(false) }
    val anyOn = views.values.any { it.heatingOn }

    Header("Home") {
        OutlinedButton(
            { goingAway = true },
            Modifier.heightIn(min = 48.dp),
            enabled = !house.phoneOffline && views.values.all { it.heatingOn },
            border = BorderStroke(1.dp, palette.line),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.ink),
        ) {
            Glyph(Icons.Away, 20.dp)
            Text("Away", Modifier.padding(start = 8.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    if (views.values.all { it.settings == null }) {
        // Readings normally arrive at once, so only explain if they don't.
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(1500)
            slow = true
        }
        if (slow || house.phoneOffline || house.unreadable) Column(Modifier.padding(horizontal = 16.dp)) {
            Note(
                if (house.unreadable) "This app is out of date" else if (house.phoneOffline) "Your phone is offline" else "Getting the latest",
                if (house.unreadable) "It can't read the thermostats' settings. The heating carries on by itself." else "Nothing has been received yet.", fill = palette.background,
            )
        }
        return
    }
    BoxWithConstraints {
        // On a taller phone the graphs grow to fill the screen.
        val spare = ((maxHeight - 690.dp) / 2).coerceIn(0.dp, 64.dp)
        val colours = palette
        Column(Modifier.fillMaxSize().scrolls(rememberScrollState(), colours.ground)) {
            Column(Modifier.padding(horizontal = 12.dp)) {
            HouseNotes(house, views.values.toList()) { turningOn = true }
            if (anyOn) AwayBanner(model, house, views)
            }
            Column(
                Modifier.fillMaxWidth().drawBehind {
                    // The ground the house stands on, down to the bottom of the screen.
                    val top = size.height - 44.dp.toPx()
                    drawRect(colours.earth, Offset(0f, top), Size(size.width, size.height + 2000.dp.toPx()))
                }.padding(horizontal = 12.dp).padding(bottom = 24.dp),
            ) {
                Roof()
                Column(
                    Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp))
                        .background(colours.frame).padding(6.dp),
                    Arrangement.spacedBy(8.dp),
                ) {
                    for (view in views.values) FloorOfHouse(model, view, house.now, 80.dp + spare)
                }
            }
        }
    }

    if (goingAway) AwaySheet(house, views, close = { goingAway = false }, start = model::startAway)
    if (turningOn) TurnOn(close = { turningOn = false }) { model.setHeating(true) }
}

@Composable
fun TurnOn(close: () -> Unit, yes: () -> Unit) = Ask(
    "Turn heating back on?", "Both floors go back to their schedules, so they may ask for heat straight away.",
    yes = "Turn on", onNo = close,
) {
    close()
    yes()
}

/** Everything that needs attention, for the whole house or for one floor. The house's notes sit on a coloured ground. */
@Composable
fun HouseNotes(house: HouseState, views: List<FloorView>, turnOn: (() -> Unit)? = null) {
    val fill = if (turnOn != null) palette.background else palette.warning
    val known = views.filter { it.settings != null }
    val off = known.filter { !it.heatingOn }
    if (off.isNotEmpty()) {
        val unconfirmed = off.filter { it.offUnconfirmed }
        val cold = off.filter { !it.stale && it.temp != null && it.temp < 100 }
        val lines = buildList {
            for (v in unconfirmed) {
                val seen = v.lastSeen?.let { ", last seen ${agoText(it, house.now)}" }.orEmpty()
                add("${v.floor.label} hasn't confirmed$seen. It may still heat.")
            }
            for (v in cold) add("${v.floor.label} is down to ${exactDegrees(v.temp!!)}. It won't warm up until you turn heating on.")
            for (v in known - off.toSet()) add("${v.floor.label} is still on. The app is trying to turn it off.")
            if (isEmpty()) {
                add((if (known.size > 1) "Neither floor will ask for heat." else "It won't ask for heat.") + " You'll be notified if a floor drops below 10°.")
            }
        }
        Note(
            if (unconfirmed.isEmpty() && off.size == known.size) "Heating off" else "Turning heating off",
            lines.joinToString("\n"), "Turn heating on".takeIf { turnOn != null }, !house.phoneOffline, fill, turnOn ?: {},
        )
    }
    if (house.phoneOffline && known.isNotEmpty()) {
        Note(
            "Your phone is offline",
            house.updated?.let { "These readings are from ${whenText(it, house.now)}. " }.orEmpty() +
                "You can make changes once you have a connection. The thermostats carry on by themselves.",
            fill = fill,
        )
    }
    for (v in views.filter { it.offline }) {
        Note(
            "${v.floor.label} was last seen ${agoText(v.lastSeen!!, house.now)}",
            if (v.heatingOn) {
                "If it still has power, it is following its saved schedule. Changes you make will wait until it reconnects."
            } else {
                "The reading shown is its last one, so it can't warn you if it gets cold."
            },
            fill = fill,
        )
    }
    for (v in views.filter { it.sensorFault }) {
        Note(
            "${v.floor.label} can't read its temperature",
            (if (v.heatingOn) "It won't turn the heating on, even if it's freezing." else "It can't warn you if it gets cold.") +
                " Check the sensor cable.",
            fill = fill,
        )
    }
    val lost = views.filter { it.heatingOn && it.timeUnknown }
    if (lost.isNotEmpty()) {
        Note(
            if (lost.size > 1) "The thermostats don't know the time" else "${lost[0].floor.label} doesn't know the time",
            "Holding the fallback temperature after a power cut. The schedule returns when the time arrives from the internet.",
            fill = fill,
        )
    }
}

@Composable
private fun AwayBanner(model: AppViewModel, house: HouseState, views: Map<Floor, FloorView>) {
    val away = views.values.filter { it.away }
    val settings = away.firstOrNull()?.settings?.away ?: return
    val waiting = away.filter { it.state.shadow?.reported?.away != it.settings?.away }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(14.dp)).background(palette.roof)
            .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Away at ${degrees(settings.target)}", color = Color.White, fontWeight = FontWeight.Bold)
            Text("Until ${whenText(settings.until, house.now)}", color = Color.White)
            for (v in waiting) Small("${v.floor.label} hasn't confirmed yet", colour = Color.White)
            for (v in views.values - away.toSet()) Small("${v.floor.label} isn't set to Away", colour = Color.White)
        }
        Button(
            model::endAway, Modifier.heightIn(min = 48.dp), enabled = !house.phoneOffline,
            colors = ButtonDefaults.buttonColors(Color.White, Color(0xFF43204F)),
        ) { Text("I'm back", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** One floor of the house: its room, then its controls and graph. */
@Composable
private fun FloorOfHouse(model: AppViewModel, view: FloorView, now: Long, graphHeight: Dp) {
    val name = view.floor.label
    val reading = 140 * LocalDensity.current.fontScale
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).room(view, now, reading)
                .clickable(onClickLabel = "Open $name") { model.openFloor(view.floor) }
                .heightIn(min = 146.dp).padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(name, Modifier.padding(end = 12.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (view.calling) Glyph(Icons.Flame, 19.dp)
                    Text(
                        view.activity, fontSize = 14.sp, lineHeight = 19.sp,
                        fontWeight = if (view.calling) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
            // The window and radiator are on the right.
            Box(Modifier.padding(end = 86.dp)) {
                Text(
                    view.temp?.let(::exactDegrees) ?: "--", maxLines = 1, softWrap = false, letterSpacing = (-1.5).sp, lineHeight = 58.sp,
                    fontWeight = FontWeight.Bold, autoSize = TextAutoSize.StepBased(20.sp, 54.sp, 1.sp),
                )
            }
            Humidity(view.humidity, onColour = true)
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, end = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Crossfade(view.headline, label = "headline") { Text(it, fontWeight = FontWeight.SemiBold) }
                Small(view.detail)
            }
            if (view.heatingOn) {
                RoundButton(Icons.Minus, "$name cooler", enabled = view.canChange) { model.nudge(view.floor, -5) }
                Spacer(Modifier.padding(4.dp))
                RoundButton(Icons.Plus, "$name warmer", enabled = view.canChange) { model.nudge(view.floor, 5) }
            }
        }
        Box(Modifier.padding(horizontal = 10.dp)) { SyncLine(view) }
        MiniGraph(
            view, now,
            Modifier.padding(top = 6.dp)
                .clickable(onClickLabel = "Open the graph") { model.go(Screen.OneFloor(view.floor, FloorTab.Now, showGraph = true)) }
                .semantics { contentDescription = "$name graph" },
            graphHeight,
        )
    }
}

/** Follows a change from the phone to the thermostat. */
@Composable
fun SyncLine(view: FloorView) {
    val state = view.state
    if (state.shadow == null) return
    var justConfirmed by remember { mutableStateOf(false) }
    var wasWaiting by remember { mutableStateOf(false) }
    LaunchedEffect(state.confirmed) {
        if (!state.confirmed) {
            wasWaiting = true
        } else if (wasWaiting) {
            wasWaiting = false
            justConfirmed = true
            delay(3000)
            justConfirmed = false
        }
    }
    val problem = state.status?.status?.error.orEmpty()
    val (icon, text) = when {
        state.sending.isNotEmpty() -> Icons.Wait to "Sending"
        !state.confirmed && problem.isNotEmpty() && problem != "sensor" -> Icons.Unit to "The thermostat couldn't use these settings"
        !state.confirmed && view.offline -> Icons.Wait to "Sent. Waiting for the thermostat to reconnect"
        !state.confirmed -> Icons.Wait to "Sent to thermostat"
        justConfirmed -> Icons.Tick to "Thermostat is using this"
        view.override?.by == Override.DEVICE -> Icons.Unit to "Changed on the thermostat"
        else -> return
    }
    Row(
        Modifier.padding(top = 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Glyph(icon, 17.dp)
        Small(text, colour = LocalContentColor.current)
    }
}
