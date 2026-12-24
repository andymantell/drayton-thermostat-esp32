package io.github.andymantell.thermostat

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.andymantell.thermostat.data.Situation
import io.github.andymantell.thermostat.model.Floor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/** The whole app as installed, with its real start-up, notifications and their button. */
@RunWith(RobolectricTestRunner::class)
class NotifierTest {
    private val app = ApplicationProvider.getApplicationContext<ThermostatApp>()
    private val manager = app.getSystemService(NotificationManager::class.java)

    @Before
    fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun titles() = manager.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TITLE).orEmpty() }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!done()) {
            assertTrue("$what: ${titles()}", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            Thread.sleep(20)
        }
    }

    @Test
    fun `a change on the thermostat is notified, and the button cancels it`() {
        app.house.play(Situation.TurnedUp)
        waitFor("shown") { titles().any { it.startsWith("Downstairs: 22° until ") } }
        val action = manager.activeNotifications.single().notification.actions.single()
        assertEquals("Back to schedule", action.title)
        action.actionIntent.send()
        waitFor("cancelled") { runBlocking { app.house.settings(Floor.Downstairs).desired.override.until == 0L } }
        waitFor("cleared") { titles().isEmpty() }
    }

    @Test
    fun `cold and fault messages come and go`() {
        app.house.play(Situation.Cold)
        waitFor("cold") { titles() == listOf("Upstairs is 9.6° and the heating is off") }
        app.repository.setHeating(true)
        app.house.play(Situation.SensorFault)
        waitFor("fault") { "Downstairs can't read the temperature" in titles() }
        app.house.backToNormal()
        waitFor("cleared") { titles().isEmpty() }
    }

    @Test
    fun `the app opens`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("readings") { app.repository.state.value.updated != null }
        }
    }
}
