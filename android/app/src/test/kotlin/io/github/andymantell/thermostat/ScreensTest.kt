package io.github.andymantell.thermostat

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import io.github.andymantell.thermostat.data.HeatingRepository
import io.github.andymantell.thermostat.data.SimulatedHouse
import io.github.andymantell.thermostat.data.Situation
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.ui.AppViewModel
import io.github.andymantell.thermostat.ui.Screen
import io.github.andymantell.thermostat.ui.ThermostatScreen
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

/**
 * Uses the app as a person would, on made-up data at a fixed time. Run with
 * `-Pscreenshots=<folder>` to save pictures of the screens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w392dp-h860dp-xhdpi")
class ScreensTest {
    @get:Rule
    val rule = createComposeRule()

    private var millis = at(THURSDAY, "18:10") * 1000
    private val house = SimulatedHouse({ millis })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var model: AppViewModel

    @Before
    fun open() {
        model = AppViewModel(HeatingRepository(house, scope), house)
        rule.setContent { ThermostatScreen(model) }
        rule.waitUntil { model.house.value.updated != null }
    }

    @After
    fun close() = scope.cancel()

    private fun shoot(name: String) {
        val folder = System.getProperty("screenshots").orEmpty()
        if (folder.isEmpty()) return
        rule.waitForIdle()
        File(folder).mkdirs()
        val image = rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        // A sheet or dialog is a window of its own, so it is drawn on top.
        ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView?.let { view ->
            rule.runOnUiThread {
                val canvas = Canvas(image)
                canvas.drawColor(0x66000000)
                canvas.translate((image.width - view.width) / 2f, (image.height - view.height) / 2f)
                view.draw(canvas)
            }
        }
        File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Lets sent changes reach the thermostats and come back. */
    private fun settle() {
        rule.mainClock.advanceTimeBy(1000)
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        millis += 2000
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
        rule.waitForIdle()
    }

    /** Waits for "Thermostat is using this" to go. */
    private fun confirmed() {
        settle()
        rule.mainClock.advanceTimeBy(4000)
        rule.waitForIdle()
    }

    private fun sent(floor: Floor) = runBlocking { house.settings(floor).desired }
    private fun tap(text: String) = rule.onNodeWithText(text).performClick()
    private fun tab(text: String) = rule.onAllNodesWithText(text).let { it[it.fetchSemanticsNodes().lastIndex] }.performClick()

    private fun play(situation: Situation) {
        rule.runOnIdle { model.play(situation) }
        settle()
    }

    @Test
    fun `home shows both floors`() {
        rule.onNodeWithText("Then 16° at 22:30", useUnmergedTree = true).assertIsDisplayed()
        shoot("home")
    }

    /** How much glowing radiator there is in the top and bottom halves of the screen. */
    private fun red(): Pair<Int, Int> {
        rule.waitForIdle()
        val image = rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        fun count(rows: IntRange) = rows.step(2).sumOf { y ->
            (0 until image.width step 2).count { x ->
                val c = image.getPixel(x, y)
                Color.red(c) > 220 && Color.green(c) < 100 && Color.blue(c) < 80
            }
        }
        return count(0 until image.height / 2) to count(image.height / 2 until image.height)
    }

    @Test
    fun `a radiator glows only while its floor asks for heat`() {
        val (upstairs, downstairs) = red()
        assertEquals(0, upstairs)
        assertTrue("$downstairs red", downstairs > 300)
        // Still switched on, and still colder than its target, but not asking.
        play(Situation.SensorFault)
        rule.mainClock.advanceTimeBy(1000)
        assertEquals(0 to 0, red())
    }

    @Test
    fun `warmer holds a new temperature until bedtime`() {
        rule.onNodeWithContentDescription("Downstairs warmer").performClick()
        rule.onNodeWithContentDescription("Downstairs warmer").performClick()
        rule.onNodeWithContentDescription("Current 18.6°, desired 21.5°", useUnmergedTree = true).assertExists()
        confirmed()
        val override = sent(Floor.Downstairs).override
        assertEquals(215, override.target)
        assertEquals(at(THURSDAY, "22:30"), override.until)
        rule.onNodeWithText("Until bedtime, 22:30").assertExists()
        tab("Downstairs")
        rule.onNodeWithText("Back to schedule").performScrollTo()
        shoot("override")
        tap("Back to schedule")
        settle()
        assertEquals(0L, sent(Floor.Downstairs).override.until)
    }

    /** Follows a change until well after the thermostat confirms it, checking that nothing moves. */
    private fun staysStill(vararg expected: String, places: () -> List<SemanticsNodeInteraction>) {
        val seen = mutableSetOf<String>()
        val before = places().map { it.getUnclippedBoundsInRoot() }
        repeat(20) {
            rule.mainClock.advanceTimeBy(400)
            millis += 400
            ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
            rule.waitForIdle()
            expected.filterTo(seen) { rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
            assertEquals("after ${(it + 1) * 400} ms", before, places().map { p -> p.getUnclippedBoundsInRoot() })
        }
        assertEquals(expected.toSet(), seen)
    }

    private fun checkNothingMoves() {
        val home = { listOf("Upstairs graph", "Downstairs cooler", "Downstairs graph").map { rule.onNodeWithContentDescription(it) } }
        val section = { listOf(rule.onNodeWithText("Temperature and humidity")) }
        rule.onNodeWithContentDescription("Upstairs warmer").performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1000)
        shoot("sending")
        staysStill("Sent to thermostat", "Thermostat is using this", places = home)
        play(Situation.TurnedUp)
        tab("Downstairs")
        rule.onNodeWithContentDescription("Downstairs warmer").performClick()
        rule.waitForIdle()
        staysStill("Sent to thermostat", "Thermostat is using this", places = section)
        tab("Home")
        tap("Away")
        rule.waitForIdle()
        rule.onNodeWithText("Start now").performScrollTo().performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1000)
        shoot("away-sending")
        staysStill("Not confirmed yet", "Both floors confirmed", places = home)
    }

    @Test
    fun `messages from the thermostat don't move the page`() = checkNothingMoves()

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun `messages don't move the page with large text`() = checkNothingMoves()

    @Test
    fun `turning the heating off doesn't move the page when it is confirmed`() {
        rule.runOnIdle { model.setHeating(false) }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("Turning heating off").assertExists()
        shoot("turning-off")
        staysStill("Turning heating off", "Heating off") {
            listOf("Upstairs graph", "Downstairs graph").map { rule.onNodeWithContentDescription(it) }
        }
    }

    @Test
    fun `dragging the graph asks whether it is once or every week`() {
        tab("Downstairs")
        shoot("now")
        val handle = hasContentDescription("Temperature from 17:00 on Thursday")
        rule.onNode(handle).performScrollTo()
        // One degree is 160 / 15 dp on the graph, and there are 2 pixels to a dp.
        rule.onNode(handle).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -2.2f * 2)) }
            up()
        }
        rule.onNodeWithText("Changed Thursday").assertIsDisplayed()
        shoot("graph")
        tap("Just this once")
        settle()
        val settings = sent(Floor.Downstairs)
        assertEquals(225, settings.dates.getValue(THURSDAY)[2].temp)
        assertEquals(205, settings.week[3][2].temp)
        rule.onNodeWithText("Thu 24 Dec has a one-off change").assertExists()
    }

    @Test
    fun `dragging a time and choosing every week changes the week`() {
        tab("Downstairs")
        val handle = hasContentDescription("Start time on Thursday")
        rule.onNode(handle).performScrollTo()
        rule.onNode(handle).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(12f, 0f)) }
            up()
        }
        tap("Every Thursday")
        settle()
        assertEquals(min("23:30"), sent(Floor.Downstairs).week[3].last().minute)
        assertTrue(sent(Floor.Downstairs).dates.isEmpty())
    }

    @Test
    fun `a running override can be dragged on the graph`() {
        rule.onNodeWithContentDescription("Downstairs warmer").performClick()
        settle()
        tab("Downstairs")
        val handle = hasContentDescription("Temporary temperature")
        rule.onNode(handle).performScrollTo()
        rule.onNode(handle).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, 2.2f * 2)) }
            up()
        }
        tap("Just this once")
        settle()
        val settings = sent(Floor.Downstairs)
        assertEquals(0L, settings.override.until)
        assertEquals(190, settings.dates.getValue(THURSDAY).first { it.minute == min("18:10") }.temp)
    }

    @Test
    fun `points can be added and removed`() {
        tab("Downstairs")
        rule.onNodeWithText("Remove point").performScrollTo().assertIsNotEnabled()
        tap("Add point")
        rule.waitForIdle()
        rule.onNodeWithText("Remove point").assertIsEnabled()
        shoot("add-point")
        rule.onNodeWithText("Remove point").performScrollTo().performClick()
        rule.onNodeWithText("Just this once").assertDoesNotExist()
    }

    @Test
    fun `the weekly schedule is edited and saved`() {
        tab("Downstairs")
        tap("Week")
        shoot("week")
        rule.onNode(hasText("Thu")).performClick()
        shoot("day")
        rule.onNodeWithText("17:00").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Raise temperature").performClick()
        shoot("entry")
        tap("Done")
        rule.onNodeWithText("Unsaved changes").assertIsDisplayed()
        tap("Save")
        settle()
        assertEquals(210, sent(Floor.Downstairs).week[3][2].temp)
        rule.onNodeWithText("Unsaved changes").assertDoesNotExist()
    }

    @Test
    fun `a day can be copied to other days`() {
        rule.runOnIdle { model.go(Screen.OneDay(Floor.Downstairs, 3)) }
        rule.onNodeWithText("Copy to days").performScrollTo().performClick()
        rule.onNodeWithText("Sat").assertExists()
        shoot("copy-sheet")
    }

    @Test
    fun `a clash with the other phone asks whose to keep`() {
        rule.runOnIdle { model.editDay(Floor.Downstairs, 3) { it.drop(1) } }
        play(Situation.EditedElsewhere)
        val theirs = sent(Floor.Downstairs).week
        rule.runOnIdle { model.saveWeek(Floor.Downstairs) }
        settle()
        rule.onNodeWithText("Someone else changed this schedule").assertExists()
        shoot("clash")
        assertEquals(theirs, sent(Floor.Downstairs).week)
        tap("Keep mine")
        settle()
        assertEquals(3, sent(Floor.Downstairs).week[3].size)
    }

    @Test
    fun `going away sets both floors`() {
        tap("Away")
        rule.waitForIdle()
        shoot("away-sheet")
        for ((row, name) in listOf("Back on" to "date-picker", "Heating back to normal from" to "time-picker")) {
            rule.onNodeWithText(row).performClick()
            rule.waitForIdle()
            shoot(name)
            rule.onAllNodesWithText("Cancel").onLast().performClick()
        }
        tap("Start now")
        confirmed()
        for (floor in Floor.entries) assertEquals(150, sent(floor).away.target)
        assertEquals(at(THURSDAY.plusDays(3), "16:00"), sent(Floor.Upstairs).away.until)
        rule.onAllNodesWithText("Until 16:00 on Sun 27 Dec").assertCountEquals(3)
        shoot("away")
        tab("Downstairs")
        shoot("away-floor")
        tab("Home")
        tap("I'm back")
        settle()
        assertEquals(0L, sent(Floor.Upstairs).away.until)
    }

    @Test
    fun `turning the heating off leaves only monitoring`() {
        tab("Settings")
        shoot("settings")
        tap("Heating")
        rule.waitForIdle()
        shoot("turn-off")
        tap("Turn off")
        settle()
        for (floor in Floor.entries) assertFalse(sent(floor).heatingOn)
        tab("Home")
        rule.onNodeWithContentDescription("Downstairs warmer").assertDoesNotExist()
        shoot("off")
        tab("Downstairs")
        shoot("off-floor")
    }

    @Test
    fun `the thermostat tab shows its details`() {
        tab("Upstairs")
        tap("Settings", first = true)
        rule.onNodeWithText("Fallback temperature").assertExists()
        shoot("thermostat")
    }

    private fun tap(text: String, first: Boolean) =
        rule.onAllNodesWithText(text).let { if (first) it[0] else it.onLast() }.performClick()

    @Test
    fun `the demo's situations are explained`() {
        rule.runOnIdle { model.go(Screen.Demo) }
        shoot("demo")
        play(Situation.Offline)
        rule.onNodeWithText("Downstairs was last seen 47 min ago").assertExists()
        shoot("offline")
        play(Situation.SensorFault)
        rule.onNodeWithText("Downstairs can't read its temperature").assertExists()
        play(Situation.TimeUnknown)
        rule.onNodeWithText("The thermostats don't know the time").assertExists()
        play(Situation.Damp)
        rule.onNodeWithContentDescription("76%, badly damp", useUnmergedTree = true).assertExists()
        shoot("damp")
        play(Situation.PhoneOffline)
        rule.onNodeWithText("Your phone is offline").assertExists()
        rule.onNodeWithContentDescription("Downstairs warmer").assertIsNotEnabled()
        play(Situation.Cold)
        rule.onNodeWithText("Upstairs is down to 9.6°", substring = true).assertExists()
        shoot("cold")
        play(Situation.TurnedUp)
        rule.onNodeWithText("Set on the thermostat").assertExists()
        shoot("turned-up")
    }

    @Test
    @Config(qualifiers = "w392dp-h860dp-night-xhdpi")
    fun `dark colours`() {
        shoot("dark-home")
        tab("Downstairs")
        shoot("dark-now")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun `large text on a small phone`() {
        shoot("large-home")
        tab("Downstairs")
        shoot("large-now")
        tap("Week")
        shoot("large-week")
        rule.onNode(hasText("Thu")).performClick()
        shoot("large-day")
    }
}
