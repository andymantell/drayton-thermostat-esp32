package io.github.andymantell.thermostat.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private fun icon(name: String, outline: String, fill: String? = null): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        fill?.let { addPath(PathParser().parsePathString(it).toNodes(), fill = SolidColor(Color.Black)) }
        addPath(
            PathParser().parsePathString(outline).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

object Icons {
    private const val HOUSE = "M3 11l9 -7l9 7M5 10v11h14v-11M5 15.5h14"
    val Plus = icon("plus", "M12 5v14M5 12h14")
    val Minus = icon("minus", "M5 12h14")
    val Back = icon("back", "M15 5l-7 7l7 7")
    val Right = icon("right", "M9 5l7 7l-7 7")
    val Home = icon("home", "M4 11l8 -7l8 7v9h-5v-6h-6v6h-5z")
    val Upstairs = icon("upstairs", HOUSE, "M5 10h14v5.5h-14z")
    val Downstairs = icon("downstairs", HOUSE, "M5 15.5h14v5.5h-14z")
    val Settings = icon("settings", "M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5v5M9 14.5v5")
    val Away = icon("away", "M4 8h16v11h-16zM9 8v-3h6v3")
    val Flame = icon("flame", "M12 3c1 4 6 6 6 11a6 6 0 0 1 -12 0c0 -3 2 -4 3 -7c1 1 2 2 2 4c1 -2 1 -5 1 -8z")
    val Unit = icon("unit", "M4 5h16v14h-16zM8 9h8M8 15h3")
    val Tick = icon("tick", "M5 13l4 4l10 -10")
    val Wait = icon("wait", "M12 7v5l3 2M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0 -18z")
}

@Composable
fun Glyph(icon: ImageVector, size: Dp = 24.dp, tint: Color = LocalContentColor.current) =
    Icon(icon, contentDescription = null, Modifier.size(size), tint)
