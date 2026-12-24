package io.github.jazztong.cocam

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.jazztong.cocam.coach.Shot
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ScreenTest {
    @get:Rule
    val camera: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @After
    fun resetDisplay() {
        device.executeShellCommand("wm size reset")
        device.executeShellCommand("wm density reset")
    }

    @Test
    fun takesAPhoto() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertNotNull(device.wait(Until.findObject(By.desc("Take photo")), 20_000))
            assertNotNull(device.wait(Until.findObject(By.text("Point the camera at the person")), 20_000))
            // The emulated camera needs a moment before it can take a picture.
            Thread.sleep(5_000)
            save("camera")
            device.findObject(By.desc("Take photo")).click()
            assertNotNull("photo saved", device.wait(Until.findObject(By.desc("Open last photo")), 30_000))
        }
    }

    /** Honor Magic V5, folded and unfolded. */
    @Test
    fun coverScreen() = showCoaching("cover", 1060, 2376)

    @Test
    fun innerScreen() = showCoaching("inner", 2172, 2352)

    private fun showCoaching(name: String, width: Int, height: Int) {
        device.executeShellCommand("wm size ${width}x$height")
        device.executeShellCommand("wm density 440")
        val photo = testPhoto()
        val people = detectPeople(photo)
        val aspect = photo.width.toFloat() / photo.height
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for ((shot, roll) in listOf(Shot.FULL_BODY to 0f, Shot.HALF_BODY to 7f, Shot.CLOSE_UP to 0f)) {
                val advice = coachPhoto(people, aspect, shot, roll)
                scenario.onActivity {
                    it.setContent {
                        CoCamTheme {
                            CameraLayout(
                                CameraState(advice, roll, aspect, zoom = 2f, zoomRange = 0.6f..10f, shot = shot),
                                CameraActions(),
                            ) { Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        }
                    }
                }
                Thread.sleep(1_500)
                assertNotNull(device.wait(Until.findObject(By.desc("Take photo")), 10_000))
                save("${name}_${shot.name.lowercase()}")
            }
        }
    }

    private fun save(name: String) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
