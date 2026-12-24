package io.github.andymantell.thermostat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.andymantell.thermostat.logic.Planned
import io.github.andymantell.thermostat.logic.Point
import io.github.andymantell.thermostat.logic.canDrag
import io.github.andymantell.thermostat.logic.epoch
import io.github.andymantell.thermostat.logic.plan
import io.github.andymantell.thermostat.logic.ukDate
import io.github.andymantell.thermostat.logic.ukTime
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.model.Reading
import io.github.andymantell.thermostat.model.Settings
import io.github.andymantell.thermostat.model.Source
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private const val HOUR = 3600L
private const val DP_PER_HOUR = 60f
private const val DAY_ROW = 26f
private const val TOP = 46f
private const val BOTTOM = 206f
private const val TIMES = 216f
private const val TIMES_LOW = 245f
private const val HUMID_TOP = 294f
private const val HUMID_BOTTOM = 346f
private const val AXIS = 356f
private const val HEIGHT = 376f
private const val Y_AXIS = 46f

/** Works in dp, with x from the left edge of the whole 96 hours. */
private class Scale(val start: Long, val low: Int, val high: Int) {
    fun x(time: Long) = (time - start) / HOUR.toFloat() * DP_PER_HOUR
    fun time(x: Float) = start + (x / DP_PER_HOUR * HOUR).toLong()
    fun y(temp: Float) = BOTTOM - (temp - low) / (high - low) * (BOTTOM - TOP)
    fun humidityY(percent: Float) = HUMID_BOTTOM - (percent - 30) / 50 * (HUMID_BOTTOM - HUMID_TOP)
}

private data class Handle(val point: Point?, val time: Boolean, val rect: Rect, val text: String, val planned: Planned) {
    val key get() = if (point == null) "override" else "${point.date}/${point.minute}/$time"
}

/** What the grey line shows. A thermostat that doesn't know the time holds its fallback. */
fun FloorView.planned(settings: Settings, now: Long, until: Long): List<Planned> = when {
    !heatingOn || sensorFault -> emptyList()
    timeUnknown -> listOf(Planned(now, until, settings.fallback, Source.Fallback, null))
    else -> settings.plan(now, until)
}

/** Readings joined into lines, broken wherever some are missing. */
private fun lines(readings: List<Reading>, step: Long, value: (Reading) -> Int?): List<List<Pair<Long, Int>>> {
    val lines = mutableListOf<MutableList<Pair<Long, Int>>>()
    for (r in readings) {
        val v = value(r) ?: continue
        val last = lines.lastOrNull()
        if (last != null && r.time - last.last().first <= step * 3 / 2) last += r.time to v else lines += mutableListOf(r.time to v)
    }
    return lines
}

private fun temperatureRange(values: List<Int>): Pair<Int, Int> =
    (if (values.any { it <= 100 }) 50 else 100) to (if (values.any { it >= 250 }) 300 else 250)

@Composable
fun GraphSection(view: FloorView, now: Long, model: AppViewModel) {
    val settings = view.settings ?: return
    val floor = view.floor
    val draft = model.graph?.takeIf { it.floor == floor }
    val shown = draft?.edit?.preview ?: settings
    val history = view.state.history
    val readings = history?.readings.orEmpty().filter { it.time > now - HORIZON }
    val future = view.heatingOn
    val planned = view.planned(shown, now, now + HORIZON)

    var looking: Long? by remember(floor) { mutableStateOf(null) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    var width by remember { mutableStateOf(0) }

    // With the heating off, the graph ends at now.
    fun centre() = if (!future) scroll.maxValue else ((HORIZON / HOUR.toFloat()) * DP_PER_HOUR * density - width * 0.42f).roundToInt()

    Section("Temperature and humidity", Modifier.padding(start = 16.dp, top = 28.dp, bottom = 8.dp))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Reading(view, looking, readings, planned, history?.step ?: 600, now, Modifier.weight(1f))
        PlainButton("Back to now") {
            looking = null
            scope.launch { scroll.animateScrollTo(centre()) }
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        width = constraints.maxWidth
        LaunchedEffect(floor, future, width) {
            withFrameNanos {} // The graph has to be measured before it can be scrolled.
            scroll.scrollTo(centre())
        }
        Graph(
            view, shown, readings, history?.step ?: 600, planned, now, draft?.selected, looking, scroll, model,
            look = {
                looking = it
                model.select(floor, null)
            },
        )
    }

    if (view.canChange) {
        ButtonPair(Modifier.padding(start = 16.dp, top = 2.dp, end = 16.dp, bottom = 12.dp)) {
            SoftButton("Add point", Modifier.weight(1f)) {
                val left = now - HORIZON + (scroll.value / density / DP_PER_HOUR * HOUR).toLong()
                val right = left + (width / density / DP_PER_HOUR * HOUR).toLong()
                val selected = draft?.selected?.let { p -> planned.find { it.slot?.date == p.date && it.slot.entry.minute == p.minute } }
                val wanted = looking?.takeIf { it > now }
                    ?: selected?.let { (it.start + it.end) / 2 }
                    ?: ((maxOf(left, now) + maxOf(right, now + HOUR)) / 2)
                model.addPoint(floor, wanted)?.let { at ->
                    looking = null
                    val x = ((at - now + HORIZON) / HOUR.toFloat() * DP_PER_HOUR * density).roundToInt()
                    if (x < scroll.value + 60 * density || x > scroll.value + width - 60 * density) {
                        scope.launch { scroll.animateScrollTo(x - width / 2) }
                    }
                }
            }
            SoftButton("Remove point", Modifier.weight(1f), draft?.selected != null) { model.removePoint(floor) }
        }
    }
    Small(
        when {
            !future -> "Drag back to see the last 48 hours. Tap the graph for a reading."
            !view.canChange -> "You can't change what's coming right now."
            view.away -> "The schedule is paused until Away ends. Grey is what's planned."
            else -> "Grey is what's planned. Drag a temperature up or down, or a time left or right. " +
                "To add a point, tap where you want it, then Add point."
        },
        Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun Reading(
    view: FloorView, at: Long?, readings: List<Reading>, planned: List<Planned>, step: Long, now: Long, modifier: Modifier,
) = FlowRow(modifier, Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    @Composable
    fun Words(text: String) = Text(text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (at == null) {
        val label = if (view.stale) "Last" else "Now"
        Words(view.temp?.let { "$label ${exactDegrees(it)}" } ?: "No reading now")
        if (view.humidity != null) Humidity(view.humidity, short = true)
    } else {
        val label = "${shortDayName(ukDate(at).dayIndex)} ${clockTime(at)}"
        if (at > now) {
            val temp = planned.find { at >= it.start && at < it.end }?.temp
            Words(if (temp == null) "$label: nothing planned" else "$label: set to ${degrees(temp)}")
        } else {
            val r = readings.minByOrNull { abs(it.time - at) }?.takeIf { abs(it.time - at) <= step && it.temp != null }
            Words(if (r == null) "$label: no reading" else "$label: ${exactDegrees(r.temp!!)}")
            if (r?.humidity != null) Humidity(r.humidity, short = true)
        }
    }
}

@Composable
private fun Graph(
    view: FloorView,
    settings: Settings,
    readings: List<Reading>,
    step: Long,
    planned: List<Planned>,
    now: Long,
    selected: Point?,
    looking: Long?,
    scroll: ScrollState,
    model: AppViewModel,
    look: (Long) -> Unit,
) {
    val colours = palette
    val measurer = rememberTextMeasurer()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    val floor = view.floor

    // While a point is being dragged, the scale stays still under the finger.
    var held: Pair<Int, Int>? by remember { mutableStateOf(null) }
    val range = held ?: temperatureRange(planned.map { it.temp } + readings.mapNotNull { it.temp })
    val scale = Scale(now - HORIZON, range.first, range.second)
    val hours = (HORIZON / HOUR).toInt() * if (view.heatingOn) 2 else 1
    val total = hours * DP_PER_HOUR + if (view.heatingOn) 0f else 36f
    val end = scale.time(total)
    val handles = if (view.canChange) handles(settings, planned, scale, now) else emptyList()

    val currentScale by rememberUpdatedState(scale)
    val currentHandles by rememberUpdatedState(handles)
    val currentLook by rememberUpdatedState(look)

    val lines = remember(readings, step) { lines(readings, step) { it.temp } to lines(readings, step) { it.humidity } }

    Box(Modifier.fillMaxWidth().height(HEIGHT.dp)) {
        Box(Modifier.horizontalScroll(scroll)) {
            Box(
                Modifier.width(total.dp).height(HEIGHT.dp).pointerInput(floor) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val at = down.position / density
                        // The nearest handle wins where their touch areas overlap.
                        val handle = currentHandles.filter { it.rect.inflateTo(48f).contains(at) }
                            .minByOrNull { (it.rect.center - at).getDistance() }
                        if (handle == null) {
                            val up = waitForUpOrCancellation()
                            if (up != null) currentLook(currentScale.time(up.position.x / density).let { (it + 300) / 600 * 600 })
                            return@awaitEachGesture
                        }
                        down.consume()
                        var point = handle.point
                        point?.let { model.select(floor, it) }
                        held = currentScale.low to currentScale.high
                        val scaleAtStart = currentScale
                        try {
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Main).changes.find { it.id == down.id } ?: break
                                if (change.changedToUpIgnoreConsumed()) break
                                change.consume()
                                val moved = (change.position - down.position) / density
                                // The override only becomes part of the day once it really moves.
                                if (point == null && abs(moved.y) > 6) point = model.editOverride(floor)
                                val p = point ?: continue
                                if (handle.time) {
                                    val start = handle.planned.slot!!.entry.minute
                                    val minute = start + (moved.x / DP_PER_HOUR * 4).roundToInt() * 15
                                    point = model.dragTime(floor, p, minute)
                                } else {
                                    val perTenth = (BOTTOM - TOP) / (scaleAtStart.high - scaleAtStart.low)
                                    val temp = ((handle.planned.temp - moved.y / perTenth) / 5).roundToInt() * 5
                                    model.dragTemp(floor, p, temp.coerceIn(scaleAtStart.low, scaleAtStart.high))
                                }
                            }
                        } finally {
                            held = null
                        }
                    }
                }.semantics {
                    contentDescription = "Graph of the last 48 hours" +
                        (if (view.heatingOn) " and the next 48 hours" else "") + ", scrolls sideways"
                },
            ) {
                Canvas(Modifier.size(total.dp, HEIGHT.dp)) {
                    drawBackground(scale, now, end, total, colours, measurer)
                    drawHistory(scale, lines.first, lines.second, colours)
                    drawPlan(scale, planned, colours, measurer, now)
                    line(scale.x(now), 42f, scale.x(now), 352f, colours.ink, 2f)
                    label("Now", scale.x(now), 38f, colours.ink, measurer, bold = true)
                    if (looking != null) line(scale.x(looking), 42f, scale.x(looking), 352f, colours.ink, 1f, dash(4f, 3f))
                }
                DayLabels(scale, now, end, total, scroll)
                for (h in handles) key(h.key) {
                    HandlePill(h, h.point != null && h.point == selected, floor, model)
                }
            }
        }
        YAxis(scale)
    }
    LaunchedEffect(selected, planned) {
        if (held != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
}

/** Grows a small handle's touch area to at least [size] each way. */
private fun Rect.inflateTo(size: Float): Rect {
    val dx = maxOf(0f, (size - width) / 2)
    val dy = maxOf(0f, (size - height) / 2)
    return Rect(left - dx, top - dy, right + dx, bottom + dy)
}

private fun handles(settings: Settings, planned: List<Planned>, scale: Scale, now: Long): List<Handle> = buildList {
    var lastLow = false
    var lastAt = 0L
    for (p in planned) {
        val point = p.slot?.let { Point(it.date, it.entry.minute) }
        val left = scale.x(p.start)
        val right = scale.x(p.end)
        if (p.canDrag(settings, now, now + HORIZON) && p.end - p.start >= 40 * 60) {
            val width = (right - left - 4).coerceIn(43f, 64f)
            val x = (left + right) / 2
            add(Handle(point, false, Rect(x - width / 2, scale.y(p.temp.toFloat()) - 14, x + width / 2, scale.y(p.temp.toFloat()) + 14), degrees(p.temp), p))
        }
        // A start time can be dragged if it is still to come, and not hidden by an override or Away.
        if (p.slot != null && p.slot.at == p.start && p.start > now && settings.away.until <= p.start) {
            val low = p.start - lastAt < 55 * 60 && !lastLow
            val y = if (low) TIMES_LOW else TIMES
            val x = scale.x(p.start)
            add(Handle(point, true, Rect(x - 24, y, x + 24, y + 28), clockTime(p.start), p))
            lastLow = low
            lastAt = p.start
        }
    }
}

@Composable
private fun HandlePill(handle: Handle, selected: Boolean, floor: Floor, model: AppViewModel) {
    val p = palette
    val r = handle.rect
    val shape = RoundedCornerShape(14.dp)
    val fill = when {
        selected -> p.action
        handle.time -> p.background
        else -> p.planned
    }
    val ink = when {
        selected -> p.onAction
        handle.time -> p.ink
        else -> p.background
    }
    val slot = handle.planned.slot
    Box(
        Modifier.offset(r.left.dp, r.top.dp).size(r.width.dp, r.height.dp)
            .clip(shape).background(if (handle.time && !selected) p.planned else p.background)
            .padding(if (handle.time && !selected) 1.5.dp else 2.dp).clip(shape).background(fill)
            .clearAndSetSemantics {
                contentDescription = when {
                    slot == null -> "Temporary temperature"
                    handle.time -> "Start time on ${dayName(slot.date.dayIndex)}"
                    else -> "Temperature from ${minuteText(slot.entry.minute)} on ${dayName(slot.date.dayIndex)}"
                }
                stateDescription = handle.text
                fun nudge(by: Int): Boolean {
                    val point = handle.point ?: model.editOverride(floor) ?: return false
                    if (handle.time) model.dragTime(floor, point, point.minute + by * 15)
                    else model.dragTemp(floor, point, handle.planned.temp + by * 5)
                    return true
                }
                customActions = listOf(
                    CustomAccessibilityAction(if (handle.time) "15 minutes later" else "Warmer") { nudge(1) },
                    CustomAccessibilityAction(if (handle.time) "15 minutes earlier" else "Cooler") { nudge(-1) },
                )
            },
        Alignment.Center,
    ) {
        Text(handle.text, color = ink, fontSize = fixed(if (handle.time) 13 else 14), lineHeight = fixed(16), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/** A text size that ignores the text setting, for labels inside the fixed-size graph. */
@Composable
private fun fixed(size: Int) = with(LocalDensity.current) { size.dp.toSp() }

/** One label for each day along the top. It stays in view while its day is on screen. */
@Composable
private fun DayLabels(scale: Scale, now: Long, end: Long, total: Float, scroll: ScrollState) {
    val density = LocalDensity.current.density
    for (date in dates(scale.start, end)) {
        val left = scale.x(epoch(date, 0)).coerceAtLeast(0f)
        val right = scale.x(epoch(date.plusDays(1), 0)).coerceAtMost(total)
        val name = when (ChronoUnit.DAYS.between(ukDate(now), date)) {
            0L -> "Today, "
            1L -> "Tomorrow, "
            else -> ""
        } + "${shortDayName(date.dayIndex)} ${date.dayOfMonth}"
        if (right - left > 60) {
            Text(
                name,
                Modifier.offset {
                    val x = maxOf(left * density, scroll.value + Y_AXIS * density).coerceAtMost((right - 128).coerceAtLeast(left) * density)
                    IntOffset(x.roundToInt(), 0)
                }.padding(horizontal = 8.dp, vertical = 3.dp),
                fontSize = fixed(14), lineHeight = fixed(20), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
            )
        }
    }
}

private fun dates(from: Long, to: Long): List<LocalDate> =
    generateSequence(ukDate(from)) { it.plusDays(1) }.takeWhile { it <= ukDate(to) }.toList()

@Composable
private fun YAxis(scale: Scale) {
    val colours = palette
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.padding(top = DAY_ROW.dp).size(Y_AXIS.dp, (HEIGHT - DAY_ROW).dp).background(colours.background)) {
        for (temp in scale.low..scale.high step 50) {
            label("${temp / 10}°", 24f, scale.y(temp.toFloat()) + 5 - DAY_ROW, colours.soft, measurer)
        }
        label("80%", 24f, scale.humidityY(80f) + 5 - DAY_ROW, colours.soft, measurer)
        label("30%", 24f, scale.humidityY(30f) + 5 - DAY_ROW, colours.soft, measurer)
    }
}

// Drawing, in dp

private fun DrawScope.line(x1: Float, y1: Float, x2: Float, y2: Float, colour: Color, width: Float = 1f, effect: PathEffect? = null) =
    drawLine(colour, Offset(x1 * density, y1 * density), Offset(x2 * density, y2 * density), width * density, pathEffect = effect)

private fun DrawScope.dash(on: Float, off: Float) = PathEffect.dashPathEffect(floatArrayOf(on * density, off * density))

/** Centred on [x], with its baseline at about [y]. */
private fun DrawScope.label(text: String, x: Float, y: Float, colour: Color, measurer: TextMeasurer, bold: Boolean = false) {
    // The graph is a fixed size, so its labels only follow the text setting a little way.
    val size = 13 * minOf(fontScale, 1.15f) / fontScale
    val style = TextStyle(colour, size.sp, if (bold) FontWeight.Bold else FontWeight.Medium, fontFamily = Figtree)
    val layout = measurer.measure(text, style)
    val corner = Offset(x * density - layout.size.width / 2f, y * density - layout.firstBaseline)
    drawText(layout, topLeft = corner)
}

private fun DrawScope.drawBackground(scale: Scale, now: Long, end: Long, total: Float, colours: Palette, measurer: TextMeasurer) {
    for (date in dates(scale.start, end)) {
        val left = scale.x(epoch(date, 0)).coerceAtLeast(0f)
        val right = scale.x(epoch(date.plusDays(1), 0)).coerceAtMost(total)
        if (ChronoUnit.DAYS.between(ukDate(now), date) % 2 != 0L && right > left) {
            drawRect(colours.altDay, Offset(left * density, 0f), Size((right - left) * density, size.height))
        }
        if (left > 0) line(left, DAY_ROW, left, 352f, colours.line)
    }
    for (temp in scale.low..scale.high step 50) line(0f, scale.y(temp.toFloat()), total, scale.y(temp.toFloat()), colours.line)
    line(0f, HUMID_BOTTOM, total, HUMID_BOTTOM, colours.line)
    for (date in dates(scale.start, end)) for (hour in 0..18 step 6) {
        val time = epoch(date, hour * 60)
        if (time in scale.start + HOUR / 2..end - HOUR / 2) label("%02d:00".format(hour), scale.x(time), AXIS + 14, colours.soft, measurer)
    }
}

private fun DrawScope.trace(line: List<Pair<Long, Int>>, x: (Long) -> Float, y: (Float) -> Float): Path = Path().apply {
    line.forEachIndexed { i, (time, value) ->
        val px = x(time) * density
        val py = y(value.toFloat()) * density
        if (i == 0) moveTo(px, py) else lineTo(px, py)
    }
}

private fun DrawScope.drawHistory(scale: Scale, temps: List<List<Pair<Long, Int>>>, humidities: List<List<Pair<Long, Int>>>, colours: Palette) {
    val heat = Brush.verticalGradient(HeatColours, startY = scale.y(150f) * density, endY = scale.y(210f) * density)
    for (line in temps) drawPath(trace(line, scale::x, scale::y), heat, style = Stroke(3 * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
    for (line in humidities) drawPath(trace(line, scale::x, scale::humidityY), colours.humidity, style = Stroke(2 * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.steps(planned: List<Planned>, x: (Long) -> Float, y: (Float) -> Float) = Path().apply {
    planned.forEachIndexed { i, p ->
        val py = y(p.temp.toFloat()) * density
        if (i == 0) moveTo(x(p.start) * density, py) else lineTo(x(p.start) * density, py)
        lineTo(x(p.end) * density, py)
    }
}

private fun DrawScope.drawPlan(scale: Scale, planned: List<Planned>, colours: Palette, measurer: TextMeasurer, now: Long) {
    for (p in planned) {
        if (p.slot == null || p.start <= now || p.slot.at != p.start) continue
        line(scale.x(p.start), scale.y(p.temp.toFloat()), scale.x(p.start), 280f, colours.planned, 1f, dash(2f, 4f))
        if (p.slot.entry.bed) label("Bedtime", scale.x(p.start), 288f, colours.soft, measurer)
    }
    drawPath(steps(planned, scale::x, scale::y), colours.planned, style = Stroke(3 * density, join = StrokeJoin.Round))
}

/** Three hours back and three ahead, for the home screen. With the heating off, six hours back. */
@Composable
fun MiniGraph(view: FloorView, now: Long, modifier: Modifier = Modifier) {
    val settings = view.settings
    val colours = palette
    val measurer = rememberTextMeasurer()
    val from = now - if (view.heatingOn) 3 * HOUR else 6 * HOUR
    val to = if (view.heatingOn) now + 3 * HOUR else now
    val planned = settings?.let { view.planned(it, now, to) }.orEmpty()
    val history = view.state.history
    val lines = lines(history?.readings.orEmpty().filter { it.time >= from }, history?.step ?: 600) { it.temp }

    Canvas(modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(12.dp)).background(colours.background)) {
        val all = planned.map { it.temp } + lines.flatten().map { it.second }
        val low = minOf(150, all.minOrNull() ?: 150) - 5
        val high = maxOf(210, all.maxOrNull() ?: 210) + 5
        val width = size.width / density
        val x = { t: Long -> 10 + (t - from) / (to - from).toFloat() * (width - 20) }
        val y = { v: Float -> 58 - (v - low) / (high - low) * 38 }
        line(x(now), 8f, x(now), 62f, colours.ink, 1.5f)
        val heat = Brush.verticalGradient(HeatColours, startY = y(150f) * density, endY = y(210f) * density)
        for (l in lines) drawPath(trace(l, x, y), heat, style = Stroke(3 * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(steps(planned, x, y), colours.planned, style = Stroke(3 * density, join = StrokeJoin.Round))
        for (p in planned) {
            if (x(p.end) - x(p.start) > 42) label(degrees(p.temp), (x(p.start) + x(p.end)) / 2, y(p.temp.toFloat()) - 6, colours.soft, measurer)
        }
        label(clockTime(from), 28f, 77f, colours.soft, measurer)
        label("Now", if (view.heatingOn) x(now) else width - 24, 77f, colours.ink, measurer, bold = true)
        if (view.heatingOn) label(clockTime(to), width - 28, 77f, colours.soft, measurer)
    }
}
