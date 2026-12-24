package io.github.andymantell.thermostat.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.andymantell.thermostat.R

/** The colours of the app. [ground] is behind the house, and a room's walls go from [wallCool] to [wallWarm]. */
@Immutable
data class Palette(
    val background: Color,
    val ink: Color,
    val soft: Color,
    val cool: Color,
    val line: Color,
    val roof: Color,
    val hot: Color,
    val warning: Color,
    val action: Color,
    val onAction: Color,
    val planned: Color,
    val humidity: Color,
    val altDay: Color,
    val stripCool: Color,
    val ground: Color,
    val earth: Color,
    val wallCool: Color,
    val wallWarm: Color,
    val frame: Color,
    val boards: Color,
    val radiator: Color,
)

val LightPalette = Palette(
    background = Color(0xFFFFFFFF),
    ink = Color(0xFF24132D),
    soft = Color(0xFF66556F),
    cool = Color(0xFFE9DCF3),
    line = Color(0xFFDCCFE5),
    roof = Color(0xFF43204F),
    hot = Color(0xFFC9360F),
    warning = Color(0xFFFFE2A8),
    action = Color(0xFF43204F),
    onAction = Color(0xFFFFFFFF),
    planned = Color(0xFF6F6675),
    humidity = Color(0xFF7B4A92),
    altDay = Color(0xFFF3F3F5),
    stripCool = Color(0xFFCDB3DE),
    ground = Color(0xFFF6C453),
    earth = Color(0xFFE9A92B),
    wallCool = Color(0xFFCFD6F4),
    wallWarm = Color(0xFFFFD3BE),
    frame = Color(0xFFFFFAFC),
    boards = Color(0xFFA9805F),
    radiator = Color(0xFFF7F3FA),
)

val DarkPalette = Palette(
    background = Color(0xFF18101D),
    ink = Color(0xFFF5EDF8),
    soft = Color(0xFFBFAECA),
    cool = Color(0xFF3A2A46),
    line = Color(0xFF46354F),
    roof = Color(0xFF6A3D79),
    hot = Color(0xFFC23A14),
    warning = Color(0xFF5A3C00),
    action = Color(0xFFE8C9F5),
    onAction = Color(0xFF2D1238),
    planned = Color(0xFFB3A8BA),
    humidity = Color(0xFFC08BD6),
    altDay = Color(0xFF251C2B),
    stripCool = Color(0xFF5A4369),
    ground = Color(0xFF1B2440),
    earth = Color(0xFF141A30),
    wallCool = Color(0xFF343A63),
    wallWarm = Color(0xFF6B3F3E),
    frame = Color(0xFF241A2B),
    boards = Color(0xFF6A4C39),
    radiator = Color(0xFFA79DB3),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

val palette: Palette @Composable get() = LocalPalette.current

/** Blue to red, for measured temperatures from 15° to 21°. */
val HeatColours = listOf(Color(0xFF2B6FD6), Color(0xFF9050B5), Color(0xFFDC3A1C))

/** The colour of a bar in the weekly schedule. */
fun Palette.scheduled(temp: Int): Color = lerp(stripCool, hot, ((temp - 150) / 60f).coerceIn(0f, 1f))

@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: Int) = Font(
    R.font.figtree,
    FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Figtree = FontFamily(figtree(400), figtree(500), figtree(600), figtree(700))

@Composable
fun ThermostatTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = if (dark) DarkPalette else LightPalette
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.action,
        onPrimary = p.onAction,
        primaryContainer = p.cool,
        onPrimaryContainer = p.ink,
        secondaryContainer = p.cool,
        onSecondaryContainer = p.ink,
        tertiaryContainer = p.cool,
        onTertiaryContainer = p.ink,
        background = p.background,
        onBackground = p.ink,
        surface = p.background,
        onSurface = p.ink,
        onSurfaceVariant = p.soft,
        surfaceContainerLowest = p.background,
        surfaceContainerLow = p.background,
        surfaceContainer = p.background,
        surfaceContainerHigh = p.background,
        surfaceContainerHighest = p.cool,
        outline = p.soft,
        outlineVariant = p.line,
        inverseSurface = Color(0xFF2C1836),
        inverseOnSurface = Color.White,
        inversePrimary = Color(0xFFFFC2AD),
    )
    val t = Typography()
    fun TextStyle.fig() = copy(fontFamily = Figtree)
    val typography = Typography(
        t.displayLarge.fig(), t.displayMedium.fig(), t.displaySmall.fig(),
        t.headlineLarge.fig(), t.headlineMedium.fig(), t.headlineSmall.fig(),
        t.titleLarge.fig(), t.titleMedium.fig(), t.titleSmall.fig(),
        t.bodyLarge.fig(), t.bodyMedium.fig(), t.bodySmall.fig(),
        t.labelLarge.fig(), t.labelMedium.fig(), t.labelSmall.fig(),
    )
    MaterialTheme(colorScheme = scheme, typography = typography) {
        CompositionLocalProvider(
            LocalPalette provides p,
            LocalTextStyle provides TextStyle(fontFamily = Figtree, fontSize = 16.sp, lineHeight = 22.sp),
            content = content,
        )
    }
}
