package io.github.andymantell.thermostat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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

/** The choices for a change that hasn't been sent, just above the navigation bar. */
@Composable
fun SaveBars(model: AppViewModel, house: HouseState) {
    val graph = model.graph
    if (graph != null && !graph.edit.isEmpty) {
        val days = graph.edit.dates
        Column(Modifier.fillMaxWidth().background(palette.cool).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Changed ${days.joinToString(" and ") { dayName(it.dayIndex) }}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                PlainButton("Discard", onClick = model::discardGraph)
            }
            ButtonPair {
                // White on the bar's own colour, so that it still looks like a button.
                val label = if (days.size == 1) "Every ${dayName(days[0].dayIndex)}" else "Every week"
                Button(
                    { model.saveGraph(weekly = true) }, Modifier.weight(1f), !house.phoneOffline,
                    colors = ButtonDefaults.buttonColors(palette.background, palette.ink),
                ) { Fitted(label, 16) }
                MainButton("Just this once", Modifier.weight(1f), !house.phoneOffline) { model.saveGraph(weekly = false) }
            }
        }
    }

    val floor = when (val s = model.screen) {
        is Screen.OneFloor -> s.floor.takeIf { s.tab == FloorTab.Week }
        is Screen.OneDay -> s.floor
        else -> null
    }
    if (floor != null && floor in model.drafts) {
        Row(
            Modifier.fillMaxWidth().background(palette.cool).padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Unsaved changes", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            PlainButton("Discard") { model.discardWeek(floor) }
            MainButton("Save", enabled = !house.phoneOffline) { model.saveWeek(floor) }
        }
    }
}
