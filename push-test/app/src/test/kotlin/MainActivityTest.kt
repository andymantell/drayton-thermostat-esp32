import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import io.github.andymantell.thermostat.pushtest.BuildConfig
import io.github.andymantell.thermostat.pushtest.MainActivity
import io.github.andymantell.thermostat.pushtest.Results
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.Security

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h700dp-xhdpi")
class MainActivityTest {
    private val app = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        Security.addProvider(FakeAndroidKeyStore())
    }

    @After
    fun tearDown() {
        Security.removeProvider("AndroidKeyStore")
    }

    @Test
    fun `asks its own built-in route for an address, with our public key`() {
        Robolectric.buildActivity(MainActivity::class.java).setup()
        val request = shadowOf(app).broadcastIntents.single { it.action == "org.unifiedpush.android.distributor.REGISTER" }
        assertEquals(app.packageName, request.`package`)
        assertEquals(BuildConfig.VAPID_PUBLIC_KEY, request.getStringExtra("vapid"))
    }

    @Test
    fun `shows results and shares them`() {
        val results = Results(app)
        results.address = "{}"
        results.add("Test 1: took 1.2 s, screen off")
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        val root = activity.window.decorView
        val found = ArrayList<View>()
        root.findViewsWithText(found, "2. Share results", View.FIND_VIEWS_WITH_TEXT)
        found.single().performClick()
        @Suppress("DEPRECATION")
        val sent = shadowOf(activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertTrue(sent.getStringExtra(Intent.EXTRA_TEXT)!!.contains("Test 1: took 1.2 s"))

        val folder = System.getProperty("screenshots").orEmpty()
        if (folder.isNotEmpty()) {
            val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(picture))
            File(folder).mkdirs()
            File(folder, "main.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
