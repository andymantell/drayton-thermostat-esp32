package io.github.andymantell.thermostat.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import io.github.andymantell.thermostat.data.HouseState
import io.github.andymantell.thermostat.data.Situation
import io.github.andymantell.thermostat.logic.ukDate
import io.github.andymantell.thermostat.model.Floor

@Composable
fun HouseSettingsScreen(model: AppViewModel, house: HouseState, views: Map<Floor, FloorView>) {
    var asking by remember { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    val on = views.values.any { it.heatingOn }
    val known = views.values.any { it.settings != null }
    // Reads it again each time the app refreshes, so it is right after coming back from Android's settings.
    val canNotify = remember(house) { NotificationManagerCompat.from(context).areNotificationsEnabled() }

    Header("Settings")
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Section("Whole house", Modifier.padding(top = 4.dp, bottom = 4.dp))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .toggleable(on, known && !house.phoneOffline, Role.Switch) { asking = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Heating", fontWeight = FontWeight.SemiBold)
                Small(
                    when {
                        on -> "On. Turn off for summer to only monitor"
                        views.values.any { it.offUnconfirmed } -> "Turning off, not confirmed yet"
                        else -> "Off on both floors. Monitoring only"
                    },
                )
            }
            Switch(on, null, enabled = known && !house.phoneOffline)
        }
        Line()

        Section("Notifications")
        Link(
            if (canNotify) "On" else "Blocked",
            if (canNotify) "Choose which ones make a sound" else "Tap to allow them in Android's settings",
        ) {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }

        if (model.demo != null) {
            Section("Demo")
            Link("Made-up data", "This version isn't connected to any heating. Try some situations") { model.go(Screen.Demo) }
        }
    }

    when (asking) {
        null -> Unit
        true -> TurnOn({ asking = null }) { model.setHeating(true) }
        false -> Ask(
            "Turn all heating off?",
            "Neither floor will ask for heat until you turn it back on in the app, however cold it gets. " +
                "You'll get a notification if a floor drops below 10°.\n\nSchedules are kept. Away and temporary changes are cancelled.",
            yes = "Turn off", onNo = { asking = null },
        ) {
            asking = null
            model.setHeating(false)
        }
    }
}

@Composable
private fun Link(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Small(detail)
        }
        Glyph(Icons.Right, 18.dp)
    }
    Line()
}

@Composable
fun DemoScreen(model: AppViewModel, house: HouseState) {
    Header("Demo", onBack = { model.go(Screen.House) })
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Small("The two thermostats here are simulated on this phone. Nothing you do affects your real heating.")
        Section("Clock")
        Text("${dayName(ukDate(house.now).dayIndex)} ${clockTime(house.now)}")
        SoftButton("Skip 1 hour", Modifier.padding(top = 10.dp).fillMaxWidth()) { model.skipHour() }
        Section("Try a situation")
        for (s in Situation.entries) Link(s.label, s.detail) { model.play(s) }
        ButtonPair(Modifier.padding(top = 20.dp)) {
            SoftButton("Fix everything", Modifier.weight(1f)) { model.backToNormal() }
            SoftButton("Start again", Modifier.weight(1f)) { model.resetDemo() }
        }
    }
}
