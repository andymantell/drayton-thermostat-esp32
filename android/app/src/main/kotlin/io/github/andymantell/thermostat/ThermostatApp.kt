package io.github.andymantell.thermostat

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import io.github.andymantell.thermostat.data.HeatingRepository
import io.github.andymantell.thermostat.data.SimulatedHouse
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ThermostatApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // The AWS version of HeatingBackend will go here once infra/ is deployed.
    val house by lazy { SimulatedHouse(store = SavedSettings(this)) }
    val repository by lazy { HeatingRepository(house, scope) }
    val notifier by lazy { Notifier(this, repository) }

    override fun onCreate() {
        super.onCreate()
        scope.launch { house.pushes.collect { notifier.receive(it) } }
        house.start(CoroutineScope(scope.coroutineContext + Dispatchers.Default))
    }

    private class SavedSettings(context: Context) : SimulatedHouse.Store {
        private val prefs = context.getSharedPreferences("demo", MODE_PRIVATE)
        override fun load(floor: Floor): String? = prefs.getString(floor.thing, null)
        override fun save(floor: Floor, settings: String) = prefs.edit { putString(floor.thing, settings) }
    }
}
