package io.github.jazztong.cocam

import android.Manifest
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmartGuideTest {
    @get:Rule
    val camera: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext.packageName

    @Before
    fun allow() {
        // Stands in for the two consent screens, which look different on every phone.
        device.executeShellCommand("appops set $app SYSTEM_ALERT_WINDOW allow")
        device.executeShellCommand("appops set $app PROJECT_MEDIA allow")
    }

    @After
    fun stop() = GuideService.stop(instrumentation.targetContext)

    @Test
    fun guidesOverAnotherCamera() {
        ActivityScenario.launch(MainActivity::class.java).use {
            device.wait(Until.findObject(By.textStartsWith("Smart")), 20_000).click()
            device.wait(Until.findObject(By.text("Start")), 10_000).click()
            assertNotNull("guide shows", device.wait(Until.findObject(By.desc("Stop guide")), 20_000))
            assertTrue("the phone's camera opens", device.wait(Until.gone(By.desc("Take photo").pkg(app)), 20_000))
            Thread.sleep(6_000)
            saveScreenshot("guide_over_camera")
        }

        // Then something laid out like a camera app, with a person in its picture.
        val photo = testPhoto()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    Box(Modifier.fillMaxSize().background(Color.Black).padding(top = 130.dp)) {
                        Image(
                            photo.asImageBitmap(), null,
                            Modifier.fillMaxWidth().aspectRatio(3f / 4), contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
            // The still picture is read once it changes; the level line keeps the screen changing.
            val step = device.wait(Until.findObject(By.textStartsWith("Take ").pkg(app)), 30_000)
            saveScreenshot("guide_over_person")
            assertNotNull("coaches on the person on screen", step)
            device.findObject(By.desc("Stop guide")).click()
            assertTrue("guide goes", device.wait(Until.gone(By.desc("Stop guide")), 10_000))
        }
    }
}
