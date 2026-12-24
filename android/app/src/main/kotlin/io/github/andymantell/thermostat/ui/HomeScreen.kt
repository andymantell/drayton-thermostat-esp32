package io.github.andymantell.thermostat.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.model.Floor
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
                if (house.unreadable) "It can't read the thermostats' settings. The heating carries on by itself." else "Nothing has been received yet.",
            )
        }
        return
    }
    BoxWithConstraints {
        // On a taller phone the graphs grow to fill the screen.
        val spare = ((maxHeight - 730.dp) / 2).coerceIn(0.dp, 64.dp)
        Column(Modifier.scrolls(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 16.dp)) {
            HouseNotes(house, views.values.toList()) { turningOn = true }
            if (anyOn) AwayBanner(model, house, views)
            Roof()
            Column(Modifier.padding(horizontal = 8.dp).border(3.dp, palette.pen).padding(3.dp)) {
                for (view in views.values) FloorOfHouse(model, view, house.now, 80.dp + spare)
            }
            Pavement()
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

/** Everything that needs attention, for the whole house or for one floor. */
@Composable
fun HouseNotes(house: HouseState, views: List<FloorView>, turnOn: (() -> Unit)? = null) = Column(Modifier.animateContentSize()) {
    val known = views.filter { it.settings != null }
    val off = known.filter { !it.heatingOn }
    if (off.isNotEmpty()) {
        val unconfirmed = off.filter { it.offUnconfirmed }
        val cold = off.filter { !it.stale && it.temp != null && it.temp < 100 }
        val lines = buildList {
            val (gone, answering) = unconfirmed.partition { it.stale }
            for (v in gone) {
                val seen = v.lastSeen?.let { ", last seen ${agoText(it, house.now)}" }.orEmpty()
                add("${v.floor.label} hasn't confirmed$seen. It may still heat.")
            }
            // Usually gone in a few seconds, so it is about as long as what replaces it.
            if (answering.size > 1) {
                add("Waiting for both floors to confirm that they are off. Until then, they may still heat.")
            } else if (answering.size == 1) {
                add("Waiting for ${answering[0].floor.label.lowercase()} to confirm that it is off. Until then, it may still heat.")
            }
            for (v in cold) add("${v.floor.label} is down to ${exactDegrees(v.temp!!)}. It won't warm up until you turn heating on.")
            for (v in known - off.toSet()) add("${v.floor.label} is still on. The app is trying to turn it off.")
            if (isEmpty()) {
                add((if (known.size > 1) "Neither floor will ask for heat." else "It won't ask for heat.") + " You'll be notified if a floor drops below 10°.")
            }
        }
        Note(
            if (unconfirmed.isEmpty() && off.size == known.size) "Heating off" else "Turning heating off",
            lines.joinToString("\n"), "Turn heating on".takeIf { turnOn != null }, !house.phoneOffline, turnOn ?: {},
        )
    }
    if (house.phoneOffline && known.isNotEmpty()) {
        Note(
            "Your phone is offline",
            house.updated?.let { "These readings are from ${whenText(it, house.now)}. " }.orEmpty() +
                "You can make changes once you have a connection. The thermostats carry on by themselves.",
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
        )
    }
    for (v in views.filter { it.sensorFault }) {
        Note(
            "${v.floor.label} can't read its temperature",
            (if (v.heatingOn) "It won't turn the heating on, even if it's freezing." else "It can't warn you if it gets cold.") +
                " Check the sensor cable.",
        )
    }
    val lost = views.filter { it.heatingOn && it.timeUnknown }
    if (lost.isNotEmpty()) {
        Note(
            if (lost.size > 1) "The thermostats don't know the time" else "${lost[0].floor.label} doesn't know the time",
            "Holding the fallback temperature after a power cut. The schedule returns when the time arrives from the internet.",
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
            // Always here, so that the page doesn't move when the thermostats answer.
            OneLine(
                when (waiting.size) {
                    0 -> if (away.size == 1) "${away[0].floor.label} confirmed" else "Both floors confirmed"
                    1 -> "${waiting[0].floor.label} not confirmed yet"
                    else -> "Not confirmed yet"
                },
                14, colour = Color.White,
            )
            for (v in views.values - away.toSet()) Small("${v.floor.label} isn't set to Away", colour = Color.White)
        }
        Button(
            model::endAway, Modifier.heightIn(min = 48.dp), enabled = !house.phoneOffline,
            colors = ButtonDefaults.buttonColors(Color.White, palette.roof),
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
            Modifier.fillMaxWidth().room(view, now, reading)
                .clickable(onClickLabel = "Open $name") { model.openFloor(view.floor) }
                .heightIn(min = 166.dp).padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                OneLine(name, 18, Modifier.padding(end = 12.dp), weight = FontWeight.Bold)
                Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (view.calling) Glyph(Icons.Flame, 19.dp)
                    OneLine(view.activity, 14, weight = if (view.calling) FontWeight.Bold else FontWeight.Medium)
                }
            }
            // The window and radiator are on the right.
            Temperatures(view, Modifier.padding(end = 80.dp, bottom = 6.dp))
            Humidity(view.humidity, onColour = true)
        }
        // Always has room for two lines, so that the page doesn't move when the first one comes or goes.
        val twoLines = with(LocalDensity.current) { 42.sp.toDp() }
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, end = 4.dp).heightIn(min = maxOf(48.dp, twoLines)), Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                view.reason?.let { OneLine(it, 16, weight = FontWeight.SemiBold) }
                SyncLine(view, view.detail)
            }
            if (view.heatingOn) {
                RoundButton(Icons.Minus, "$name cooler", enabled = view.canChange) { model.nudge(view.floor, -5) }
                Spacer(Modifier.padding(4.dp))
                RoundButton(Icons.Plus, "$name warmer", enabled = view.canChange) { model.nudge(view.floor, 5) }
            }
        }
        MiniGraph(
            view, now,
            Modifier.padding(top = 6.dp)
                .clickable(onClickLabel = "Open the graph") { model.go(Screen.OneFloor(view.floor, FloorTab.Now, showGraph = true)) }
                .semantics { contentDescription = "$name graph" },
            graphHeight,
        )
    }
}

/** The room's temperature, and a smaller one for what it should be. */
@Composable
private fun Temperatures(view: FloorView, modifier: Modifier = Modifier) = BoxWithConstraints(
    modifier.clearAndSetSemantics {
        val current = view.temp?.let(::exactDegrees) ?: "unknown"
        contentDescription = (if (view.stale) "Last reading " else "Current ") + current +
            (view.target?.temp?.takeIf { view.heatingOn }?.let { ", desired ${degrees(it)}" }.orEmpty())
    },
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    fun style(size: Float, weight: FontWeight) =
        TextStyle(fontFamily = Figtree, fontSize = size.sp, fontWeight = weight, letterSpacing = (-0.02).em)

    // Sized for the widest numbers, so that they don't change size from one reading to the next.
    val room = constraints.maxWidth
    val fit = remember(room, density) {
        fun width(text: String, style: TextStyle) = measurer.measure(text, style).size.width
        val widest = width("28.8°", style(50f, FontWeight.Bold)) + width("/28.5°", style(30f, FontWeight.SemiBold)) + with(density) { 26.dp.toPx() }
        minOf(1f, room / widest)
    }
    val labels = with(density) { minOf(12.sp.toDp(), 14.dp).toSp() }

    @Composable
    fun RowScope.Number(text: String, label: String, style: TextStyle, colour: Color = LocalContentColor.current) =
        Column(Modifier.alignByBaseline()) {
            // The same depth below each baseline puts the labels in line.
            val depth = with(density) { (50 * fit * 0.24f).sp.toDp() }
            Text(text, Modifier.paddingFromBaseline(bottom = depth), colour, style = style, maxLines = 1, softWrap = false)
            Text(label, fontSize = labels, lineHeight = 1.2.em, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
        }
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Number(view.temp?.let(::exactDegrees) ?: "--", if (view.stale) "Last reading" else "Current", style(50 * fit, FontWeight.Bold))
        val target = view.target?.temp?.takeIf { view.heatingOn }
        if (target != null) {
            Number("/", "", style(30 * fit, FontWeight.Normal), palette.soft)
            Number(degrees(target), "Desired", style(30 * fit, FontWeight.SemiBold))
        }
    }
}

/** Follows a change from the phone to the thermostat. Null when there is nothing to say. */
@Composable
private fun syncing(view: FloorView): Pair<ImageVector, String>? {
    val state = view.state
    var justConfirmed by remember { mutableStateOf(false) }
    var wasWaiting by remember { mutableStateOf(false) }
    LaunchedEffect(state.confirmed) {
        if (state.shadow == null) return@LaunchedEffect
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
    return when {
        state.shadow == null -> null
        state.sending.isNotEmpty() -> Icons.Wait to "Sending"
        !state.confirmed && problem.isNotEmpty() && problem != "sensor" -> Icons.Unit to "Thermostat couldn't use this"
        !state.confirmed && view.offline -> Icons.Wait to "Waiting for it to reconnect"
        !state.confirmed -> Icons.Wait to "Sent to thermostat"
        justConfirmed -> Icons.Tick to "Thermostat is using this"
        else -> null
    }
}

/**
 * Normally [text]. While a change is on its way to the thermostat, its progress takes the same
 * place, so nothing else on the screen moves.
 */
@Composable
fun SyncLine(view: FloorView, text: String, size: Int = 14, colour: Color = palette.soft, align: Alignment = Alignment.CenterStart) {
    val sync = syncing(view)
    Crossfade(sync, if (sync != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier, label = "sync") {
        if (it == null) {
            OneLine(text, size, colour = colour, align = align)
        } else {
            val ink = LocalContentColor.current
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                Arrangement.spacedBy(6.dp, if (align == Alignment.Center) Alignment.CenterHorizontally else Alignment.Start),
                Alignment.CenterVertically,
            ) {
                Glyph(it.first, 16.dp, tint = ink)
                OneLine(it.second, size, Modifier.weight(1f, fill = false), colour = ink)
            }
        }
    }
}
