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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.github.andymantell.thermostat.model.Floor

/** The doll's house on the home screen. Everything here is drawn in dp. */
private fun DrawScope.inDp(draw: DrawScope.() -> Unit) {
    val dp = density
    withTransform({ scale(dp, dp, Offset.Zero) }, draw)
}

private fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, colour: Color, corner: Float = 0f) =
    drawRoundRect(colour, Offset(x, y), Size(w, h), CornerRadius(corner))

private fun DrawScope.shape(colour: Color, vararg points: Pair<Float, Float>) = drawPath(
    Path().apply {
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
        close()
    },
    colour,
)

private val Wood = Color(0xFF7B4A2C)
private val Plum = Color(0xFF5C2A3F)
private val Amber = Color(0xFFFFC94D)
private val LampLight = Color(0xFFFFF0B8)

/** The colour of a room's walls, from cool to warm. */
@Composable
fun wallColour(view: FloorView): Color {
    val warmth = (((view.temp ?: 170) - 150) / 50f).coerceIn(0f, 1f)
    val colour by animateColorAsState(lerp(palette.wallCool, palette.wallWarm, warmth), label = "wall")
    return colour
}

@Composable
fun Roof(modifier: Modifier = Modifier) {
    val p = palette
    Canvas(modifier.fillMaxWidth().height(70.dp)) {
        val w = size.width / density
        val h = size.height / density
        inDp {
            box(w * 0.77f, 10f, 24f, 46f, Color(0xFF7A3B52))
            box(w * 0.77f - 4, 5f, 32f, 9f, Plum, 3f)
            shape(p.roof, w / 2 to 2f, w to h, 0f to h)
            // The front edge, a little lighter.
            shape(lerp(p.roof, Color.White, 0.16f), w / 2 to 2f, w to h, w - 22 to h, w / 2 to 12f, 22f to h, 0f to h)
            val window = Offset(w / 2, h * 0.64f)
            drawCircle(Color(0xFFFFE7A6), 13f, window)
            drawLine(p.roof, window - Offset(13f, 0f), window + Offset(13f, 0f), 2.5f)
            drawLine(p.roof, window - Offset(0f, 13f), window + Offset(0f, 13f), 2.5f)
        }
    }
}

/**
 * The room behind a floor's readings: a bedroom upstairs and a living room downstairs. [reading] is
 * the width the writing on the left needs. The furniture is left out if there isn't space for it.
 */
@Composable
fun Modifier.room(view: FloorView, now: Long, reading: Float): Modifier {
    val p = palette
    val wall = wallColour(view)
    val heat = radiatorHeat(view)
    return drawBehind {
        drawRect(wall)
        val w = size.width / density
        val h = size.height / density
        inDp {
            val ground = h - BOARDS
            val furnished = w - 190 >= reading
            wallpaper(w, ground, p)
            window(w - 72, ground - 88, now, p)
            if (furnished) if (view.floor == Floor.Upstairs) bed(w - 182, ground, p) else sofa(w - 188, ground, now)
            boards(w, h, p)
            radiator(w - 80, ground - 4, 7, heat, p)
        }
    }
}

private const val BOARDS = 12f

/** A floor with a radiator in the middle, for the top of a floor's own page. */
@Composable
fun Skirting(view: FloorView, modifier: Modifier = Modifier) {
    val p = palette
    val heat = radiatorHeat(view)
    Canvas(modifier.fillMaxWidth().height(58.dp)) {
        val w = size.width / density
        val h = size.height / density
        inDp {
            boards(w, h, p)
            radiator(w / 2 - 58, h - BOARDS - 4, 13, heat, p)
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

private fun DrawScope.radiator(left: Float, bottom: Float, bars: Int, heat: () -> Float, p: Palette) {
    val glow = heat()
    val width = bars * 9f - 1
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
        for (i in 0..2) {
            val x = left + width * (0.2f + 0.3f * i)
            val wisp = Path().apply {
                moveTo(x, top - 4)
                quadraticTo(x - 5, top - 9, x, top - 13)
                quadraticTo(x + 5, top - 17, x, top - 21)
            }
            drawPath(wisp, Color(0xFFE4351A).copy(alpha = 0.8f * glow), style = Stroke(2.5f, cap = StrokeCap.Round))
        }
    }
    val lit = lerp(Color(0xFFD62612), Color(0xFFFF4A26), glow)
    val colour = lerp(p.radiator, lit, minOf(1f, glow * 1.4f))
    val shade = lerp(colour, Color.Black, 0.22f)
    box(left + 5, bottom - 2, 4f, 6f, shade)
    box(left + width - 9, bottom - 2, 4f, 6f, shade)
    box(left + 2, top + 5, width - 4, 3f, shade)
    box(left + 2, bottom - 8, width - 4, 3f, shade)
    repeat(bars) {
        box(left + it * 9, top, 8f, 30f, shade, 3f)
        box(left + it * 9, top, 6.2f, 30f, colour, 3f)
    }
}

private fun DrawScope.wallpaper(w: Float, ground: Float, p: Palette) {
    var x = 18f
    while (x < w) {
        drawLine(p.ink.copy(alpha = 0.035f), Offset(x, 0f), Offset(x, ground), 2f)
        x += 26
    }
}

private fun DrawScope.boards(w: Float, h: Float, p: Palette) {
    box(0f, h - BOARDS, w, BOARDS, p.boards)
    box(0f, h - BOARDS, w, 2f, lerp(p.boards, Color.White, 0.25f))
}

/** Shows the sky as it is now. */
private fun DrawScope.window(x: Float, y: Float, now: Long, p: Palette) {
    val sky = skyAt(now)
    box(x, y, 48f, 40f, p.frame, 3f)
    box(x + 4, y + 4, 40f, 32f, sky)
    if (isNight(now)) crescent(Offset(x + 33, y + 13), 5f, sky)
    box(x + 23, y + 4, 2f, 32f, p.frame)
    for (side in listOf(x - 7, x + 44)) box(side, y - 3, 11f, 46f, Color(0xFF8A6BB0), 2f)
    box(x - 10, y - 5, 68f, 3f, Plum, 1.5f)
}

private fun DrawScope.bed(x: Float, ground: Float, p: Palette) {
    box(x, ground - 48, 7f, 48f, Wood, 3f)
    box(x + 4, ground - 22, 84f, 15f, Wood, 3f)
    box(x + 82, ground - 22, 6f, 22f, Wood, 2f)
    box(x + 7, ground - 34, 76f, 16f, Color.White, 5f)
    box(x + 10, ground - 43, 25f, 14f, Color(0xFFF4F0FF), 6f)
    box(x + 36, ground - 37, 50f, 24f, Color(0xFF5D77C9), 6f)
    box(x + 36, ground - 37, 9f, 24f, Color(0xFF8FA3E2), 3f)
}

private fun DrawScope.sofa(x: Float, ground: Float, now: Long) {
    // A lamp, lit after dark.
    if (isNight(now)) {
        val lamp = Offset(x + 6, ground - 62)
        drawCircle(Brush.radialGradient(listOf(LampLight.copy(alpha = 0.8f), LampLight.copy(alpha = 0f)), lamp, 34f), 34f, lamp)
    }
    box(x + 4.5f, ground - 56, 3f, 56f, Plum)
    box(x - 3, ground - 3, 18f, 3f, Plum, 1.5f)
    shape(Amber, x + 1 to ground - 72, x + 11 to ground - 72, x + 17 to ground - 55, x - 5 to ground - 55)
    val red = Color(0xFF9E3557)
    val seat = lerp(red, Color.White, 0.14f)
    val dark = lerp(red, Color.Black, 0.18f)
    val left = x + 21
    box(left + 6, ground - 40, 64f, 30f, red, 8f)
    box(left + 11, ground - 21, 54f, 14f, seat, 4f)
    box(left, ground - 27, 13f, 23f, dark, 6f)
    box(left + 63, ground - 27, 13f, 23f, dark, 6f)
    box(left + 4, ground - 5, 5f, 5f, Plum)
    box(left + 67, ground - 5, 5f, 5f, Plum)
    rotate(-8f, Offset(left + 22, ground - 27)) { box(left + 14, ground - 35, 16f, 15f, Amber, 3f) }
}
