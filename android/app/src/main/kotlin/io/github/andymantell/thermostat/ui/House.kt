package io.github.andymantell.thermostat.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.github.andymantell.thermostat.model.Floor

// The doll's house: pen lines, with colour kept for warmth. Everything here is drawn in dp.

private val LampLight = Color(0xFFFFE7A6)

private fun DrawScope.inDp(draw: DrawScope.() -> Unit) {
    val dp = density
    withTransform({ scale(dp, dp, Offset.Zero) }, draw)
}

/** Part of the drawing, kept as path data so that it is only parsed once. */
private class Ink(data: String, private val width: Float, private val filled: Boolean = false) {
    private val path = PathParser().parsePathString(data).toPath()

    fun DrawScope.draw(pen: Color, paper: Color) {
        if (filled) drawPath(path, paper)
        drawPath(path, pen, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Draws with (0, 0) at the left of the skirting board. */
private fun DrawScope.furniture(parts: List<Ink>, x: Float, ground: Float, pen: Color, paper: Color) = translate(x, ground) {
    for (part in parts) with(part) { draw(pen, paper) }
}

private val Bed = listOf(
    Ink("M0 0V-43M0 -10H80M80 0V-27", 3f),
    Ink("M2 -10V-26H74Q80 -26 80 -18V-10Z", 2f, filled = true),
    Ink("M5 -27Q3 -39 15 -39H25Q34 -39 33 -27Z", 2f, filled = true),
    Ink("M38 -26Q35 -18 38 -10M46 -20H72M49 -15H70", 1.2f),
)
private val Lamp = listOf(Ink("M-9 0V-17M9 0V-17M-12 -17H12M0 -17V-26", 2.2f))
private val Shade = Ink("M-5 -41H5L10 -26H-10Z", 2.2f, filled = true)
private val Sofa = listOf(
    Ink("M6 -14V-36Q6 -43 13 -43H51Q58 -43 58 -36V-14", 2.2f, filled = true),
    Ink("M32 -42V-17M4 -5V0M60 -5V0", 1.5f),
    Ink("M0 -5V-22Q0 -27 5 -27T10 -22V-16H54V-22Q54 -27 59 -27T64 -22V-5Z", 2.2f, filled = true),
)

/** The colour of a room's walls, from cool to warm. */
@Composable
fun wallColour(view: FloorView): Color {
    val warmth = (((view.temp ?: 170) - 150) / 40f).coerceIn(0f, 1f)
    val colour by animateColorAsState(lerp(palette.wallCool, palette.wallWarm, warmth), label = "wall")
    return colour
}

@Composable
fun Roof(modifier: Modifier = Modifier) {
    val pen = palette.pen
    val paper = palette.background
    Canvas(modifier.fillMaxWidth().height(72.dp)) {
        val w = size.width / density
        val h = size.height / density
        inDp {
            fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float) =
                drawLine(pen, Offset(x1, y1), Offset(x2, y2), width, StrokeCap.Round)

            val chimney = w * 0.76f
            line(chimney, 8f, chimney, 44f, 2.5f)
            line(chimney + 25, 8f, chimney + 25, 58f, 2.5f)
            line(chimney - 4, 8f, chimney + 29, 8f, 2.5f)
            drawPath(Path().apply { moveTo(2f, h); lineTo(w / 2, 4f); lineTo(w - 2, h); close() }, paper)
            // Two lines for the edge of the roof, with a little shading inside.
            for ((inset, width) in listOf(0f to 3f, 16f to 1.5f)) {
                val top = 4 + inset * 0.6f
                line(2 + inset, h - 1.5f, w / 2, top, width)
                line(w / 2, top, w - 2 - inset, h - 1.5f, width)
            }
            line(2f, h - 1.5f, w - 2, h - 1.5f, 3f)
            for (i in 0..8) if (64 + i * 12 < w / 2 - 18) line(54f + i * 8, h - 8, 64f + i * 12, h - 14 - i * 2.2f, 0.8f)
            val window = Offset(w / 2, h * 0.62f)
            drawCircle(paper, 14f, window)
            drawCircle(pen, 14f, window, style = Stroke(2.5f))
            line(window.x - 14, window.y, window.x + 14, window.y, 1.5f)
            line(window.x, window.y - 14, window.x, window.y + 14, 1.5f)
        }
    }
}

/** The line the house stands on. */
@Composable
fun Pavement() {
    val pen = palette.pen
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val w = size.width / density
        inDp {
            drawLine(pen, Offset(0f, 1f), Offset(w, 1f), 2.5f, StrokeCap.Round)
            for (x in listOf(12f, 38f, 64f, w - 52, w - 26, w - 4)) drawLine(pen, Offset(x, 6f), Offset(x - 5, 13f), 1f, StrokeCap.Round)
        }
    }
}

private const val BOARDS = 11f

/**
 * The room behind a floor's readings: a bedroom upstairs and a living room downstairs. [reading] is
 * the width the writing on the left needs. The furniture is left out if there isn't space for it.
 */
@Composable
fun Modifier.room(view: FloorView, now: Long, reading: Float): Modifier {
    val pen = palette.pen
    val paper = palette.background
    val wall = wallColour(view)
    val heat = radiatorHeat(view)
    return clipToBounds().drawBehind {
        drawRect(wall)
        val w = size.width / density
        val h = size.height / density
        inDp {
            val ground = h - BOARDS
            // The ceiling. Upstairs, it is the bottom of the roof.
            if (view.floor == Floor.Downstairs) drawLine(pen, Offset(0f, 1.5f), Offset(w, 1.5f), 3f)
            window(w - 72, ground - 92, now, pen, paper)
            if (w - 190 >= reading) {
                if (view.floor == Floor.Upstairs) {
                    furniture(Bed, w - 178, ground, pen, paper)
                } else {
                    val lit = isNight(now)
                    val bulb = Offset(w - 176, ground - 33)
                    if (lit) drawCircle(Brush.radialGradient(listOf(LampLight, LampLight.copy(alpha = 0f)), bulb, 32f), 32f, bulb, alpha = 0.7f)
                    furniture(Lamp, w - 176, ground, pen, paper)
                    furniture(listOf(Shade), w - 176, ground, pen, if (lit) LampLight else paper)
                    furniture(Sofa, w - 156, ground, pen, paper)
                }
            }
            boards(w, h, pen)
            radiator(w - 78, ground - 5, 7, heat, pen, paper)
        }
    }
}

/** A floor with a radiator in the middle, for the top of a floor's own page. */
@Composable
fun Skirting(view: FloorView, modifier: Modifier = Modifier) {
    val pen = palette.pen
    val paper = palette.background
    val heat = radiatorHeat(view)
    Canvas(modifier.fillMaxWidth().height(58.dp)) {
        val w = size.width / density
        val h = size.height / density
        inDp {
            boards(w, h, pen)
            radiator(w / 2 - 58, h - BOARDS - 5, 13, heat, pen, paper)
        }
    }
}

/** 0 for a cold radiator. While the floor is asking for heat, it breathes between 0.75 and 1. */
@Composable
private fun radiatorHeat(view: FloorView): () -> Float {
    val on by animateFloatAsState(if (view.calling) 1f else 0f, tween(900), label = "radiator")
    if (!view.calling) return { on }
    val breath by rememberInfiniteTransition(label = "glow")
        .animateFloat(1f, 0.75f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "glow")
    return { on * breath }
}

private val Wisp = PathParser().parsePathString("M0 0Q-5 -5 0 -9T0 -17").toPath()

private fun DrawScope.radiator(left: Float, bottom: Float, bars: Int, heat: () -> Float, pen: Color, paper: Color) {
    val glow = heat()
    val width = bars * 9f
    val top = bottom - 30
    if (glow > 0) {
        val centre = Offset(left + width / 2, top + 13)
        val reach = width * 0.5f + 34
        // Squashed, so that a wide radiator doesn't light the whole wall.
        withTransform({ scale(1f, 46 / reach, centre) }) {
            drawCircle(
                Brush.radialGradient(
                    0f to Color(0xFFFF3B1F).copy(alpha = 0.75f * glow), 0.55f to Color(0xFFFF6A3C).copy(alpha = 0.38f * glow),
                    1f to Color(0x00FF6A3C), center = centre, radius = reach,
                ),
                reach, centre,
            )
        }
        for (i in 0..2) translate(left + width * (0.2f + 0.3f * i), top - 5) {
            drawPath(Wisp, Color(0xFFE4351A), alpha = glow, style = Stroke(2.5f, cap = StrokeCap.Round))
        }
    }
    // Stays clearly red at the bottom of each breath.
    val red = minOf(1f, glow * 1.4f)
    val fill = lerp(paper, lerp(Color(0xFFD62612), Color(0xFFFF4A26), glow), red)
    val edge = lerp(pen, Color(0xFFA81D0A), red)
    for (x in listOf(left + 5, left + width - 5)) drawLine(edge, Offset(x, bottom), Offset(x, bottom + 5), 2f)
    repeat(bars) {
        val corner = Offset(left + it * 9, top)
        drawRoundRect(fill, corner, Size(9f, 30f), CornerRadius(3.5f))
        drawRoundRect(edge, corner, Size(9f, 30f), CornerRadius(3.5f), style = Stroke(1.8f))
    }
}

/** The floor, cut through and shaded with short strokes. */
private fun DrawScope.boards(w: Float, h: Float, pen: Color) {
    val top = h - BOARDS
    drawLine(pen, Offset(0f, top), Offset(w, top), 2f)
    drawLine(pen, Offset(0f, h - 0.75f), Offset(w, h - 0.75f), 1.5f)
    var x = 22f
    while (x < w - 6) {
        drawLine(pen, Offset(x, top + 3), Offset(x - 4, h - 3), 1f, StrokeCap.Round)
        x += 33
    }
}

/** Shows the sky as it is now. */
private fun DrawScope.window(x: Float, y: Float, now: Long, pen: Color, paper: Color) {
    val sky = skyAt(now)
    drawRect(paper, Offset(x, y), Size(48f, 42f))
    drawRect(sky, Offset(x + 4, y + 4), Size(40f, 34f))
    if (isNight(now)) crescent(Offset(x + 34, y + 13), 5f, sky)
    drawRect(paper, Offset(x + 22.5f, y), Size(3f, 42f))
    drawRect(pen, Offset(x + 4, y + 4), Size(18.5f, 34f), style = Stroke(1.2f))
    drawRect(pen, Offset(x + 25.5f, y + 4), Size(18.5f, 34f), style = Stroke(1.2f))
    drawRect(pen, Offset(x, y), Size(48f, 42f), style = Stroke(2f))
    drawLine(pen, Offset(x - 5, y + 45), Offset(x + 53, y + 45), 2f, StrokeCap.Round)
}
