package io.github.jazztong.cocam

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class SmartGuideTest {
    @get:Rule
    val camera: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext.packageName

    @Before
    fun allow() {
        closeSystemBoxes()
        // Stands in for the two consent screens, which look different on every phone.
        device.executeShellCommand("appops set $app SYSTEM_ALERT_WINDOW allow")
        device.executeShellCommand("appops set $app PROJECT_MEDIA allow")
    }

    @After
    fun stop() {
        CameraControl.alsoCamera = null
        GuideService.stop(instrumentation.targetContext)
    }

    private var cardTexts = emptyList<String>()

    /** The card redraws all the time, so the screen is never idle and remembered texts go stale. */
    @RequiresApi(34)
    private fun cardSays(part: String, seconds: Int): Boolean {
        Configurator.getInstance().waitForIdleTimeout = 200
        val end = System.currentTimeMillis() + seconds * 1000
        var redrawn = 0
        while (true) {
            automation.clearCache()
            cardTexts = try {
                device.findObjects(By.pkg(app)).mapNotNull { it.text }
            } catch (_: StaleObjectException) {
                // It was redrawn halfway, so nothing was read yet.
                if (redrawn++ < 10) continue
                emptyList()
            }
            if (cardTexts.any { part in it }) return true
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(300)
        }
    }

    @Test
    fun guidesOverAnotherCamera() {
        ActivityScenario.launch(MainActivity::class.java).use {
            device.wait(Until.findObject(By.text("Start guiding")), 20_000).click()
            assertNotNull("guide shows", device.wait(Until.findObject(By.desc("Guide menu")), 20_000))
            assertTrue("the phone's camera opens", device.wait(Until.gone(By.text("Start guiding").pkg(app)), 20_000))
            Thread.sleep(6_000)
            saveScreenshot("guide_over_camera")
        }

        // Over anything else it is in the way.
        val card = By.desc("Guide menu")
        assertNotNull("guide shows over the camera", device.wait(Until.findObject(card), 5_000))
        device.pressHome()
        assertTrue("guide hides over another app", device.wait(Until.gone(card), 15_000))
        ActivityScenario.launch(MainActivity::class.java).use {
            val back = device.wait(Until.findObject(By.text("Back to the camera")), 20_000)
            assertNotNull("can stop from there", device.findObject(By.text("Stop guide")))
            Thread.sleep(3_000)
            assertFalse("guide hides over Co Cam", device.hasObject(card))
            saveScreenshot("guide_away")
            back.click()
            assertNotNull("guide comes back with the camera", device.wait(Until.findObject(card), 20_000))
        }

        // Then something laid out like a camera app, with a person in its picture.
        val photo = testPhoto()
        CameraControl.alsoCamera = app
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { CameraLike(photo) } }
            // Her face fills the picture at 1x, which is too close.
            val zoom = cardSays("zoom in to 2×", 30)
            assertNotNull("shows the best shot", device.wait(Until.findObject(By.desc("The best shot")), 10_000))
            saveScreenshot("guide_over_person")
            // The person in the small picture must not be coached as a second one.
            assertTrue("still one person, but says $cardTexts", cardSays("zoom in to 2×", 5) && cardTexts.none { it.startsWith("Group") || it.startsWith("Family") })
            assertTrue("coaches on the person on screen, but says $cardTexts", zoom)
            // The emulator is slow here, and sometimes loses a tap.
            for (tap in 1..4) {
                clickSteadily(By.desc("Guide menu"))
                if (cardSays("Best shot picture", 5)) break
            }
            saveScreenshot("guide_menu")
            clickSteadily(By.text("2×"))
            val end = System.currentTimeMillis() + 15_000
            while (cardSays("zoom in", 0) && System.currentTimeMillis() < end) Thread.sleep(300)
            val follows = cardTexts.isNotEmpty() && cardTexts.none { "zoom in" in it }
            if (!follows) saveState("does_not_follow")
            assertTrue("follows the zoom, but says $cardTexts", follows)

            scenario.onActivity { it.setContent { CameraLike(emptyScene()) } }
            assertTrue("frames the place, but says $cardTexts", cardSays("view alone", 10))
            // The box itself must never be taken for a person.
            repeat(8) {
                Thread.sleep(1_000)
                val alone = cardSays("view alone", 0)
                assertTrue("still sees nobody, but says $cardTexts", alone)
            }
            saveScreenshot("guide_over_empty")
            clickSteadily(By.desc("The best shot"))
            assertTrue("previews, but says $cardTexts", cardSays("Tap to go back", 10))
            Thread.sleep(1_000)
            saveScreenshot("guide_sample")
            clickSteadily(By.text("Tap to go back"))
            assertTrue("guides again, but says $cardTexts", cardSays("view alone", 10))
            clickSteadily(By.desc("Guide menu"))
            assertTrue("menu opens, but says $cardTexts", cardSays("Stop guide", 10))
            clickSteadily(By.text("Stop guide"))
            assertTrue("guide goes", device.wait(Until.gone(By.desc("Guide menu")), 10_000))
        }
    }

    /** How hard the app works while it guides, which is what makes a phone warm. Held by hand, a picture never quite stops. */
    @Test
    fun restsBetweenLooks() {
        val photo = testPhoto()
        CameraControl.alsoCamera = app
        ActivityScenario.launch(MainActivity::class.java).use {
            device.wait(Until.findObject(By.text("Start guiding")), 20_000).click()
            assertNotNull("guide shows", device.wait(Until.findObject(By.desc("Guide menu")), 20_000))
            assertTrue("the phone's camera opens", device.wait(Until.gone(By.text("Start guiding").pkg(app)), 20_000))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var sway by mutableStateOf(0f)
            scenario.onActivity { it.setContent { CameraLike(photo, sway = sway) } }
            val from = System.currentTimeMillis()
            val swaying = Thread {
                try {
                    while (true) {
                        sway = 0.004f * sin((System.currentTimeMillis() - from) / 250f)
                        Thread.sleep(33)
                    }
                } catch (_: InterruptedException) {
                }
            }.apply { start() }
            Thread.sleep(20_000)
            val guiding = work(15_000)
            GuideService.stop(instrumentation.targetContext)
            assertTrue("guide goes", device.wait(Until.gone(By.desc("Guide menu")), 10_000))
            Thread.sleep(3_000)
            val alone = work(10_000)
            swaying.interrupt()
            val lines = (guiding.keys + alone.keys).map { Triple(it, guiding[it] ?: 0f, alone[it] ?: 0f) }.sortedByDescending { it.second }
                .filter { it.second + it.third >= 0.5f }.map { (name, with, without) -> "%-18s %5.1f %5.1f".format(name, with, without) }
            saveText("work.txt", listOf("percent of one core   guiding, only the picture", "all %.1f %.1f".format(guiding.values.sum(), alone.values.sum())) + lines)
        }
    }

    /** What each kind of thread of the app takes of one core, in percent. */
    private fun work(durationMs: Long): Map<String, Float> {
        fun ticks() = File("/proc/self/task").listFiles().orEmpty().mapNotNull { task ->
            val stat = runCatching { File(task, "stat").readText() }.getOrNull() ?: return@mapNotNull null
            val name = stat.substringAfter('(').substringBeforeLast(')')
            val numbers = stat.substringAfterLast(") ").split(" ")
            task.name to (name to numbers[11].toLong() + numbers[12].toLong())
        }.toMap()
        val before = ticks()
        Thread.sleep(durationMs)
        return ticks().entries.groupBy({ it.value.first.replace(Regex("\\d+"), "#") }) { (id, now) -> now.second - (before[id]?.second ?: 0) }
            // A tick is a hundredth of a second.
            .mapValues { (_, spent) -> spent.sum() * 1000f / durationMs }
    }

    /** Switches on the real accessibility service, over a stand-in for a camera app. */
    @Test
    fun setsTheCamera() {
        automation
        val service = "$app/io.github.jazztong.cocam.CameraControl"
        CameraControl.alsoCamera = app
        DebugLog.turn(instrumentation.targetContext, true)
        device.executeShellCommand("settings put secure enabled_accessibility_services $service")
        device.executeShellCommand("settings put secure accessibility_enabled 1")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                device.wait(Until.findObject(By.text("Start guiding")), 20_000).click()
                assertNotNull("guide shows", device.wait(Until.findObject(By.desc("Guide menu")), 20_000))
                assertTrue("the phone's camera opens", device.wait(Until.gone(By.text("Start guiding").pkg(app)), 20_000))
                assertNotNull("service runs", CameraControl.running)
            }
            val photo = testPhoto()
            var mode by mutableStateOf("PHOTO")
            var zoom by mutableStateOf("1")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.setContent {
                        CameraLike(photo, zoom.toFloat())
                        Column(Modifier.fillMaxSize(), Arrangement.Bottom) {
                            Choices(listOf("0.5", "1", "2", "3", "6"), zoom, mark = "x") { zoom = it }
                            Choices(listOf("NIGHT", "PORTRAIT", "PHOTO", "VIDEO"), mode) { mode = it }
                        }
                    }
                }
                val end = System.currentTimeMillis() + 40_000
                while ((mode != "PORTRAIT" || zoom == "1") && System.currentTimeMillis() < end) Thread.sleep(300)
                Thread.sleep(2_000)
                saveScreenshot("sets_the_camera")
                cardSays("", 5)
                assertEquals("mode, with $cardTexts", "PORTRAIT", mode)
                assertTrue("zoom is $zoom", zoom == "2" || zoom == "3")
                val chosen = zoom
                val read = CountDownLatch(1)
                var noted = ""
                DebugLog.read { lines, kept, pictures ->
                    noted = "$kept ${lines.joinToString("\n")} ${pictures.size} pictures"
                    read.countDown()
                }
                assertTrue(read.await(10, TimeUnit.SECONDS))
                for (part in listOf("PORTRAIT (chosen)", "Parts of the camera", "Tapped PORTRAIT", "Camera picture: ", "on PORTRAIT", "on $chosen.0,")) {
                    assertTrue("notes $part, but has $noted", part in noted)
                }
                assertFalse("keeps pictures", " 0 pictures" in noted)
                assertTrue("nothing to set by hand, but says $cardTexts", cardTexts.none { it.startsWith("Switch to") })

                // A choice by hand stays.
                mode = "VIDEO"
                Thread.sleep(6_000)
                assertEquals("hands off", "VIDEO", mode)
                assertEquals("no runaway zoom", chosen, zoom)
            }
        } finally {
            device.executeShellCommand("settings delete secure enabled_accessibility_services")
            CameraControl.alsoCamera = null
            DebugLog.turn(instrumentation.targetContext, false)
        }
    }
}

/** A row of texts with one chosen, which is how camera apps show modes and zooms. */
@Composable
private fun Choices(names: List<String>, chosen: String, mark: String = "", onChoose: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 40.dp), Arrangement.SpaceEvenly) {
        for (name in names) {
            val isChosen = name == chosen
            Text(
                if (isChosen) name + mark else name,
                Modifier.selectable(isChosen) { onChoose(name) }.padding(8.dp),
                color = if (isChosen) Color.Yellow else Color.White,
            )
        }
    }
}

/** Black bars around a picture, as in most camera apps. */
@Composable
private fun CameraLike(picture: Bitmap, zoom: Float = 1f, sway: Float = 0f) {
    Box(Modifier.fillMaxSize().background(Color.Black).padding(top = 130.dp)) {
        Image(
            picture.asImageBitmap(), null,
            Modifier.fillMaxWidth().aspectRatio(3f / 4).clipToBounds()
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = sway * size.width
                    transformOrigin = TransformOrigin(0.45f, 0.3f)
                },
            contentScale = ContentScale.Crop,
        )
    }
}

/** Sky over grass. */
private fun emptyScene() = createBitmap(600, 800).applyCanvas {
    drawColor(0xFF8EC5F0.toInt())
    drawRect(0f, 480f, 600f, 800f, Paint().apply { color = 0xFF5E8F45.toInt() })
}
