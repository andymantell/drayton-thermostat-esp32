package io.github.andymantell.thermostat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.logic.epoch
import io.github.andymantell.thermostat.logic.ukDate
import io.github.andymantell.thermostat.logic.ukTime
import io.github.andymantell.thermostat.model.Floor
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, minute: Int, hint: String?, close: () -> Unit, choose: (Int) -> Unit) {
    val state = rememberTimePickerState(minute / 60, minute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                TimePicker(state)
                if (hint != null) Small(hint)
            }
        },
        confirmButton = {
            MainButton("Set") {
                choose(state.hour * 60 + state.minute)
                close()
            }
        },
        dismissButton = { PlainButton("Cancel", onClick = close) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AwaySheet(house: HouseState, views: Map<Floor, FloorView>, close: () -> Unit, start: (Int, Long) -> Unit) {
    val today = ukDate(house.now)
    val current = views.values.firstNotNullOfOrNull { v -> v.settings?.away?.takeIf { v.away } }
    var temp by remember { mutableStateOf(current?.target ?: 150) }
    var date by remember { mutableStateOf(current?.let { ukDate(it.until) } ?: today.plusDays(3)) }
    var minute by remember {
        mutableStateOf(current?.let { ukTime(it.until).run { hour * 60 + minute } } ?: (16 * 60))
    }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    val until = epoch(date, minute)

    Sheet(if (current == null) "Going away" else "Change Away", close) {
        Text("Both floors hold one temperature, then go back to their schedules.", Modifier.padding(top = 6.dp))
        Stepper(temp, "temperature") { temp += it }
        Line()
        PickRow("Back on", dateText(date)) { pickingDate = true }
        Line()
        PickRow("Heating back to normal from", minuteText(minute)) { pickingTime = true }
        Line()
        Small("The house starts warming up then, so choose a time a little before you get home.", Modifier.padding(top = 8.dp))
        ErrorText("Choose a time later than now.".takeIf { until <= house.now })
        ButtonPair(Modifier.padding(top = 18.dp)) {
            SoftButton("Cancel", Modifier.weight(1f), onClick = close)
            MainButton(if (current == null) "Start now" else "Save", Modifier.weight(1f), until > house.now) {
                start(temp, until)
                close()
            }
        }
    }

    if (pickingTime) TimeDialog("Heating back to normal from", minute, null, { pickingTime = false }) { minute = it }
    if (pickingDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = pickerDate(utcTimeMillis) >= today
                override fun isSelectableYear(year: Int) = year >= today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                MainButton("Set", Modifier.padding(end = 8.dp, bottom = 8.dp)) {
                    state.selectedDateMillis?.let { date = pickerDate(it) }
                    pickingDate = false
                }
            },
            dismissButton = { PlainButton("Cancel") { pickingDate = false } },
        ) { DatePicker(state) }
    }
}

/** The date picker works in midnights, UTC. */
private fun pickerDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
private fun PickRow(label: String, value: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClickLabel = "Change", onClick = onClick),
    Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
    Text(value, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)
}
