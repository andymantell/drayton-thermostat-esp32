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

/** The colours of the app, which looks like a pen drawing. A room's walls go from [wallCool] to [wallWarm]. */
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
    val pen: Color,
    val wallCool: Color,
    val wallWarm: Color,
)

val LightPalette = Palette(
    background = Color(0xFFFFFFFF),
    ink = Color(0xFF1C2740),
    soft = Color(0xFF56617A),
    cool = Color(0xFFE6EBFB),
    line = Color(0xFFD3DAEA),
    roof = Color(0xFF22304A),
    hot = Color(0xFFC9360F),
    warning = Color(0xFFFFE2A8),
    action = Color(0xFF22304A),
    onAction = Color(0xFFFFFFFF),
    planned = Color(0xFF686E7A),
    humidity = Color(0xFF7B4A92),
    altDay = Color(0xFFF3F3F5),
    stripCool = Color(0xFFB9C6EC),
    pen = Color(0xFF22304A),
    wallCool = Color(0xFFE6EBFB),
    wallWarm = Color(0xFFFFE4D9),
)

val DarkPalette = Palette(
    background = Color(0xFF12182A),
    ink = Color(0xFFEEF2FB),
    soft = Color(0xFFAFB9D0),
    cool = Color(0xFF28324E),
    line = Color(0xFF37425F),
    roof = Color(0xFF3A4A70),
    hot = Color(0xFFC23A14),
    warning = Color(0xFF5A3C00),
    action = Color(0xFFC9D6F8),
    onAction = Color(0xFF16203A),
    planned = Color(0xFFAAB1C0),
    humidity = Color(0xFFC08BD6),
    altDay = Color(0xFF1B2236),
    stripCool = Color(0xFF45527A),
    pen = Color(0xFFC3CFEC),
    wallCool = Color(0xFF202B4C),
    wallWarm = Color(0xFF4A2E36),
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
        inverseSurface = Color(0xFF22304A),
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
