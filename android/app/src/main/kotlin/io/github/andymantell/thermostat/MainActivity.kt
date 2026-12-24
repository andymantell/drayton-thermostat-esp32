package io.github.andymantell.thermostat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.notify.Notifier
import io.github.andymantell.thermostat.ui.AppViewModel
import io.github.andymantell.thermostat.ui.ThermostatScreen

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels {
        val app = application as ThermostatApp
        viewModelFactory { initializer { AppViewModel(app.repository, app.house, app.notifier::forget) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openFloor(intent)
        setContent { ThermostatScreen(model) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFloor(intent)
    }

    private fun openFloor(intent: Intent) {
        val name = intent.getStringExtra(Notifier.EXTRA_FLOOR)
        Floor.entries.find { it.name == name }?.let(model::openFloor)
    }
}
