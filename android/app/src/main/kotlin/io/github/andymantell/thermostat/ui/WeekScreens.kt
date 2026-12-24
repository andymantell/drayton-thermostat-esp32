package io.github.andymantell.thermostat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.logic.ukTime
import io.github.andymantell.thermostat.logic.with
import io.github.andymantell.thermostat.logic.without
import io.github.andymantell.thermostat.model.Day
import io.github.andymantell.thermostat.model.Entry
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.MAX_ENTRIES
import io.github.andymantell.thermostat.model.MINUTES_PER_DAY

private fun nowOn(day: Int, house: HouseState): Int? =
    ukTime(house.now).let { if (it.toLocalDate().dayIndex == day) it.hour * 60 + it.minute else null }

@Composable
fun WeekTab(model: AppViewModel, house: HouseState, view: FloorView) {
    val week = model.week(view.floor) ?: return
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Small(
            if (view.heatingOn) {
                "${view.floor.label} repeats this every week. For a change on just one day, use Now."
            } else {
                "Heating is off, so this schedule is paused. It is kept for when you turn heating on."
            },
            Modifier.padding(bottom = 8.dp),
        )
        for (day in 0..6) {
            val minute = nowOn(day, house)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 58.dp)
                    .clickable(onClickLabel = "Edit ${dayName(day)}") { model.go(Screen.OneDay(view.floor, day)) },
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Fitted(
                    shortDayName(day), 16,
                    Modifier.width(42.dp).then(if (minute != null) Modifier.border(1.5.dp, palette.ink, RoundedCornerShape(12.dp)) else Modifier),
                )
                Strip(week, day, minute, Modifier.weight(1f).height(34.dp), labels = false)
                Glyph(Icons.Right, 18.dp)
            }
            Line()
        }
        Hours(Modifier.padding(start = 56.dp, end = 32.dp))
        SoftButton("Copy this week to ${view.floor.other.label.lowercase()}", Modifier.fillMaxWidth().padding(top = 20.dp)) {
            model.copyWeek(view.floor)
        }
    }
}

@Composable
private fun Hours(modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics {}, Arrangement.SpaceBetween) {
        for (hour in listOf("00:00", "06:00", "12:00", "18:00", "24:00")) Fitted(hour, 13, Modifier.widthIn(max = 44.dp), palette.soft, FontWeight.Medium)
    }

/** A day as bars: taller and redder is warmer. */
@Composable
private fun Strip(week: List<Day>, day: Int, now: Int?, modifier: Modifier, labels: Boolean) {
    val colours = palette
    val measurer = rememberTextMeasurer()
    // Until the first change, the last temperature of the day before is still running.
    val before = week[(day + 6) % 7].last()
    val entries = if (week[day].first().minute > 0) listOf(before.copy(minute = 0)) + week[day] else week[day]
    val spoken = week[day].joinToString { "${degrees(it.temp)} from ${minuteText(it.minute)}" }
    Canvas(modifier.semantics { contentDescription = spoken }) {
        entries.forEachIndexed { i, e ->
            val start = e.minute / 1440f * size.width
            val end = (entries.getOrNull(i + 1)?.minute ?: MINUTES_PER_DAY) / 1440f * size.width
            val top = size.height * (1 - ((e.temp - 100) / 120f).coerceIn(0.16f, 1f))
            val corner = CornerRadius(4.dp.toPx())
            val bar = Path().apply {
                addRoundRect(RoundRect(Rect(start, top, maxOf(start, end - 2.dp.toPx()), size.height), corner, corner, CornerRadius.Zero, CornerRadius.Zero))
            }
            drawPath(bar, colours.scheduled(e.temp))
            if (labels) {
                val text = measurer.measure(degrees(e.temp), TextStyle(colours.ink, 13.sp, FontWeight.SemiBold, fontFamily = Figtree))
                if (end - start > text.size.width) {
                    drawText(text, topLeft = Offset((start + end - text.size.width) / 2, top - text.size.height - 2.dp.toPx()))
                }
            }
        }
        if (now != null) {
            val x = now / 1440f * size.width
            drawLine(colours.ink, Offset(x, -4.dp.toPx()), Offset(x, size.height + 4.dp.toPx()), 2.dp.toPx())
        }
    }
}

@Composable
fun DayScreen(model: AppViewModel, house: HouseState, floor: Floor, day: Int) {
    val week = model.week(floor) ?: return
    val entries = week[day]
    var editing by remember(floor, day) { mutableStateOf<Entry?>(null) }
    var adding by remember(floor, day) { mutableStateOf(false) }
    var copying by remember(floor, day) { mutableStateOf(false) }

    Header(dayName(day), onBack = { model.go(Screen.OneFloor(floor, FloorTab.Week)) }) { Small(floor.label) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(2.dp)) {
            for (d in 0..6) {
                val selected = d == day
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                        .background(if (selected) palette.action else Color.Transparent)
                        .selectable(selected, role = Role.Tab) { model.go(Screen.OneDay(floor, d)) }
                        .semantics { contentDescription = dayName(d) },
                    Alignment.Center,
                ) {
                    Fitted(shortDayName(d), 15, Modifier.padding(horizontal = 2.dp), if (selected) palette.onAction else palette.ink)
                }
            }
        }
        Strip(week, day, nowOn(day, house), Modifier.padding(top = 34.dp).fillMaxWidth().height(92.dp), labels = true)
        Hours(Modifier.padding(bottom = 14.dp))
        entries.forEachIndexed { i, e ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClickLabel = "Change") { editing = e },
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Text(minuteText(e.minute), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                val end = entries.getOrNull(i + 1)?.let { minuteText(it.minute) }
                    ?: "${minuteText(week[(day + 1) % 7].first().minute)} ${shortDayName((day + 1) % 7)}"
                Small((if (e.bed) "Bedtime, until " else "until ") + end, Modifier.weight(1f), if (e.bed) palette.ink else palette.soft)
                Text(degrees(e.temp), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Glyph(Icons.Right, 18.dp)
            }
            Line()
        }
        ButtonPair(Modifier.padding(top = 20.dp)) {
            SoftButton("Add a time", Modifier.weight(1f), entries.size < MAX_ENTRIES) { adding = true }
            SoftButton("Copy to days", Modifier.weight(1f)) { copying = true }
        }
        if (entries.size >= MAX_ENTRIES) Small("A day can have up to $MAX_ENTRIES times.", Modifier.padding(top = 8.dp))
    }

    val old = editing
    if (old != null || adding) {
        EntrySheet(
            old, entries,
            close = {
                editing = null
                adding = false
            },
            save = { new -> model.editDay(floor, day) { d -> (if (old != null) d - old else d).with(new) } },
            remove = { model.editDay(floor, day) { d -> d.without(old!!.minute) } },
        )
    }
    if (copying) CopySheet(day, { copying = false }) { model.copyDay(floor, day, it) }
}

@Composable
private fun EntrySheet(old: Entry?, day: Day, close: () -> Unit, save: (Entry) -> Unit, remove: () -> Unit) {
    var entry by remember { mutableStateOf(old ?: Entry(12 * 60, 190)) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Sheet(if (old == null) "Add a time" else "Change this time", close) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp).clickable(onClickLabel = "Change the time") { picking = true },
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Text("Starts at", fontWeight = FontWeight.SemiBold)
            Text(minuteText(entry.minute), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)
        }
        Stepper(entry.temp, "temperature") { entry = entry.copy(temp = entry.temp + it) }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(entry.bed, role = Role.Checkbox) { entry = entry.copy(bed = it) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(entry.bed, null, Modifier.padding(end = 12.dp))
            Text("This is bedtime", fontWeight = FontWeight.Medium)
        }
        Small("A temporary change ends at bedtime.")
        ErrorText(error)
        ButtonPair(Modifier.padding(top = 18.dp)) {
            if (old == null) {
                SoftButton("Cancel", Modifier.weight(1f), onClick = close)
            } else {
                SoftButton("Remove", Modifier.weight(1f)) {
                    if (day.size < 2) {
                        error = "Each day needs at least one time."
                    } else {
                        remove()
                        close()
                    }
                }
            }
            MainButton("Done", Modifier.weight(1f)) {
                if (day.any { it != old && it.minute == entry.minute }) {
                    error = "There is already a change at ${minuteText(entry.minute)}."
                } else {
                    save(entry)
                    close()
                }
            }
        }
    }
    if (picking) {
        TimeDialog("Starts at", entry.minute, null, { picking = false }) {
            entry = entry.copy(minute = it)
            error = null
        }
    }
}

@Composable
private fun CopySheet(day: Int, close: () -> Unit, copy: (Set<Int>) -> Unit) {
    val weekend = day > 4
    var chosen by remember { mutableStateOf((0..6).filter { it != day && it > 4 == weekend }.toSet()) }
    Sheet("Copy ${dayName(day)} to", close) {
        for (d in (0..6) - day) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(d in chosen, role = Role.Checkbox) { chosen = if (it) chosen + d else chosen - d },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(d in chosen, null, Modifier.padding(end = 12.dp))
                Text(dayName(d), fontWeight = FontWeight.Medium)
            }
        }
        ButtonPair(Modifier.padding(top = 18.dp)) {
            SoftButton("Cancel", Modifier.weight(1f), onClick = close)
            MainButton("Copy", Modifier.weight(1f), chosen.isNotEmpty()) {
                copy(chosen)
                close()
            }
        }
    }
}
