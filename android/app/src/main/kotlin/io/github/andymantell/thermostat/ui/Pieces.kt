package io.github.andymantell.thermostat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

@Composable
fun Header(title: String, onBack: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = if (onBack == null) 16.dp else 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (onBack != null) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = "Back", role = Role.Button, onClick = onBack)
                .semantics { contentDescription = "Back" },
            Alignment.Center,
        ) { Glyph(Icons.Back) }
    }
    Text(
        title, Modifier.weight(1f).semantics { heading() },
        fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold,
    )
    end()
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier.padding(top = 28.dp, bottom = 8.dp)) =
    Text(title, modifier.semantics { heading() }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun Small(text: String, modifier: Modifier = Modifier, colour: Color = palette.soft) =
    Text(text, modifier, colour, fontSize = 14.sp, lineHeight = 19.sp)

/** One line that is always the same height, for words that change while the page is being used. */
@Composable
fun OneLine(
    text: String, size: Int, modifier: Modifier = Modifier, colour: Color = LocalContentColor.current,
    weight: FontWeight = FontWeight.Normal, align: Alignment = Alignment.CenterStart,
) = Box(modifier.height(with(LocalDensity.current) { (size * 1.36f).sp.toDp() }), align) {
    Text(
        text, color = colour, maxLines = 1, softWrap = false, fontWeight = weight,
        lineHeight = 1.3.em, autoSize = TextAutoSize.StepBased(8.sp, size.sp, 0.5.sp),
    )
}

/** One line that shrinks to fit, for places that can't grow with a large text setting. */
@Composable
fun Fitted(text: String, largest: Int, modifier: Modifier = Modifier, colour: Color = LocalContentColor.current, weight: FontWeight = FontWeight.SemiBold) =
    Text(
        text, modifier, colour, maxLines = 1, softWrap = false, fontWeight = weight, textAlign = TextAlign.Center,
        lineHeight = 1.1.em, autoSize = TextAutoSize.StepBased(8.sp, largest.sp, 0.5.sp),
    )

@Composable
fun SoftButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, modifier.heightIn(min = 48.dp), enabled,
    colors = ButtonDefaults.buttonColors(
        palette.cool, palette.ink,
        palette.cool.copy(alpha = 0.5f), palette.ink.copy(alpha = 0.45f),
    ),
    contentPadding = PaddingValues(horizontal = 16.dp),
) { ButtonText(text) }

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, modifier.heightIn(min = 48.dp), enabled,
    contentPadding = PaddingValues(horizontal = 16.dp),
) { ButtonText(text) }

@Composable
fun PlainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(onClick, modifier.heightIn(min = 48.dp), enabled) { ButtonText(text) }

@Composable
private fun ButtonText(text: String) =
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)

@Composable
fun ButtonPair(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), content = content)

/** A temperature that rolls up or down when it changes. */
@Composable
fun Rolling(temp: Int?, modifier: Modifier = Modifier, show: @Composable (String) -> Unit) = AnimatedContent(
    temp, modifier, contentAlignment = Alignment.Center, label = "temperature",
    transitionSpec = {
        val up = (targetState ?: 0) > (initialState ?: 0)
        (slideInVertically { if (up) it / 3 else -it / 3 } + fadeIn(tween(160))) togetherWith
            (slideOutVertically { if (up) -it / 3 else it / 3 } + fadeOut(tween(100))) using SizeTransform(clip = false)
    },
) { show(it?.let(::degrees) ?: "--") }

/** Fades content out where it scrolls under whatever is above it. */
@Composable
fun Modifier.scrolls(state: ScrollState): Modifier {
    val colour = palette.background
    return drawWithContent {
        drawContent()
        val depth = minOf(state.value.toFloat(), 14.dp.toPx())
        if (depth > 0) drawRect(Brush.verticalGradient(listOf(colour, colour.copy(alpha = 0f)), endY = depth), size = size.copy(height = depth))
    }.verticalScroll(state)
}

@Composable
fun RoundButton(
    icon: ImageVector,
    label: String,
    size: Dp = 48.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val fill = palette.action
    val ink = palette.onAction
    val haptics = LocalHapticFeedback.current
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, spring(dampingRatio = 0.5f, stiffness = 800f), label = "press")
    Box(
        Modifier.size(size).scale(scale).clip(CircleShape)
            .background(if (enabled) fill else fill.copy(alpha = 0.35f))
            .clickable(touches, ripple(), enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onClick()
            }
            .semantics { contentDescription = label },
        Alignment.Center,
    ) { Glyph(icon, tint = ink) }
}

/** A temperature with a button each side. */
@Composable
fun Stepper(temp: Int, what: String, enabled: Boolean = true, change: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(vertical = 14.dp),
    Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    RoundButton(Icons.Minus, "Lower $what", enabled = enabled && temp > 50) { change(-5) }
    Rolling(temp) { Text(it, fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold) }
    RoundButton(Icons.Plus, "Raise $what", enabled = enabled && temp < 300) { change(5) }
}

@Composable
fun <T> Segments(options: List<T>, chosen: T, label: (T) -> String, choose: (T) -> Unit) {
    val at by animateFloatAsState(options.indexOf(chosen).toFloat(), spring(stiffness = 500f), label = "tab")
    val fill = palette.action
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp)
            .clip(RoundedCornerShape(26.dp)).background(palette.cool).padding(4.dp)
            .drawBehind {
                val width = size.width / options.size
                drawRoundRect(fill, Offset(width * at, 0f), Size(width, size.height), CornerRadius(22.dp.toPx()))
            }
            .selectableGroup(),
    ) {
        for (option in options) {
            val selected = option == chosen
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp))
                    .selectable(selected, role = Role.Tab) { choose(option) },
                Alignment.Center,
            ) {
                val ink by animateColorAsState(if (selected) palette.onAction else palette.ink, label = "tab")
                Fitted(label(option), 16, Modifier.padding(horizontal = 6.dp), ink)
            }
        }
    }
}

@Composable
fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Surface(
    selected, onClick, modifier.heightIn(min = 44.dp),
    shape = RoundedCornerShape(22.dp),
    color = if (selected) palette.action else Color.Transparent,
    contentColor = if (selected) palette.onAction else palette.ink,
    border = if (selected) null else BorderStroke(1.dp, palette.line),
) {
    Box(Modifier.padding(horizontal = 15.dp), Alignment.Center) { Text(text, fontWeight = FontWeight.Medium) }
}

/** Something that needs attention. */
@Composable
fun Note(title: String, text: String, button: String? = null, enabled: Boolean = true, onClick: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(14.dp))
        .background(palette.warning).padding(horizontal = 16.dp, vertical = 12.dp),
) {
    Text(title, fontWeight = FontWeight.Bold)
    Text(text, fontSize = 15.sp, lineHeight = 21.sp)
    if (button != null) MainButton(button, Modifier.padding(top = 10.dp), enabled, onClick)
}

@Composable
fun Line() = HorizontalDivider(color = palette.line)

@Composable
fun Fact(name: String, value: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Text(name, color = palette.soft)
        Spacer(Modifier.width(16.dp))
        value()
    }
    Line()
}

@Composable
fun Fact(name: String, value: String) =
    Fact(name) { Text(value, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End) }

private val DROP = PathParser().parsePathString(
    "M6.5 1.2C8.6 4.6 11.7 7.4 11.7 10.8a5.2 5.2 0 0 1 -10.4 0C1.3 7.4 4.4 4.6 6.5 1.2z",
)

/** One blue drop is good, two yellow is damp and three orange is badly damp. */
@Composable
fun Drops(damp: Damp) {
    val (fill, edge) = when (damp) {
        Damp.Good -> Color(0xFF2F86EA) to Color(0xFF174F94)
        Damp.Yes -> Color(0xFFFFD21F) to Color(0xFF7A5A00)
        Damp.Badly -> Color(0xFFFF8A1F) to Color(0xFF8A3A00)
    }
    Canvas(Modifier.size(width = (13 * damp.drops).dp, height = 17.dp)) {
        val path: Path = DROP.toPath()
        scale(density, density, pivot = Offset.Zero) {
            repeat(damp.drops) { i ->
                translate(left = 13f * i) {
                    drawPath(path, fill)
                    drawPath(path, edge, style = Stroke(1.3f))
                }
            }
        }
    }
}

@Composable
fun Humidity(percent: Int?, onColour: Boolean = false, short: Boolean = false) {
    if (percent == null) {
        Small("No humidity reading", colour = if (onColour) LocalContentColor.current else palette.soft)
        return
    }
    val damp = dampness(percent)
    val words = "$percent%" + (damp.label?.let { ", $it" } ?: if (short) "" else " humidity")
    Row(
        Modifier.clip(RoundedCornerShape(13.dp))
            .background(if (onColour) palette.background else Color.Transparent)
            .padding(horizontal = if (onColour) 9.dp else 0.dp, vertical = 3.dp)
            .clearAndSetSemantics { contentDescription = words + if (short) " humidity" else "" },
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Drops(damp)
        Text(words, color = palette.ink, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    close, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
) {
    CompositionLocalProvider(LocalContentColor provides palette.ink) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()
                .padding(horizontal = 20.dp).padding(bottom = 22.dp),
        ) {
            Text(title, Modifier.semantics { heading() }, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun Ask(title: String, text: String, yes: String, no: String = "Cancel", onNo: () -> Unit, onClose: () -> Unit = onNo, onYes: () -> Unit) =
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = { Text(text, fontSize = 16.sp, lineHeight = 22.sp) },
        confirmButton = { MainButton(yes, onClick = onYes) },
        dismissButton = { PlainButton(no, onClick = onNo) },
    )

@Composable
fun ErrorText(text: String?) {
    if (text != null) {
        Text(
            text, Modifier.padding(top = 8.dp),
            color = if (palette == DarkPalette) Color(0xFFFFAB91) else Color(0xFFA82300),
            fontWeight = FontWeight.SemiBold,
        )
    }
}
