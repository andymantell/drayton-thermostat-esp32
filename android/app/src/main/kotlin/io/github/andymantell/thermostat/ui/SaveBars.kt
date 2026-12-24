package io.github.andymantell.thermostat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.model.Floor

/** The choices for a change that hasn't been sent, just above the navigation bar. */
@Composable
fun SaveBars(model: AppViewModel, house: HouseState) {
    val floor = when (val s = model.screen) {
        is Screen.OneFloor -> s.floor.takeIf { s.tab == FloorTab.Week }
        is Screen.OneDay -> s.floor
        else -> null
    }
    Bar(model.graph?.takeIf { !it.edit.isEmpty }) { GraphBar(it, model, !house.phoneOffline) }
    Bar(floor?.takeIf { it in model.drafts }) { WeekBar(it, model, !house.phoneOffline) }
}

/** Slides [content] up while there is something to save, and keeps showing it on the way out. */
@Composable
private fun <T : Any> Bar(what: T?, content: @Composable (T) -> Unit) = AnimatedContent(
    what, contentKey = { it != null }, label = "save",
    transitionSpec = {
        (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut()) using SizeTransform()
    },
) { if (it != null) content(it) else Spacer(Modifier.fillMaxWidth()) }

@Composable
private fun GraphBar(graph: GraphDraft, model: AppViewModel, online: Boolean) {
    val days = graph.edit.dates
    Column(Modifier.fillMaxWidth().background(palette.cool).padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Changed ${days.joinToString(" and ") { dayName(it.dayIndex) }}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            PlainButton("Discard", onClick = model::discardGraph)
        }
        ButtonPair {
            // The page's own colour, so that it still looks like a button on the bar.
            val label = if (days.size == 1) "Every ${dayName(days[0].dayIndex)}" else "Every week"
            Button(
                { model.saveGraph(weekly = true) }, Modifier.weight(1f).heightIn(min = 48.dp), online,
                colors = ButtonDefaults.buttonColors(palette.background, palette.ink),
            ) { Fitted(label, 16) }
            MainButton("Just this once", Modifier.weight(1f), online) { model.saveGraph(weekly = false) }
        }
    }
}

@Composable
private fun WeekBar(floor: Floor, model: AppViewModel, online: Boolean) = Row(
    Modifier.fillMaxWidth().background(palette.cool).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text("Unsaved changes", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
    PlainButton("Discard") { model.discardWeek(floor) }
    MainButton("Save", enabled = online) { model.saveWeek(floor) }
}
