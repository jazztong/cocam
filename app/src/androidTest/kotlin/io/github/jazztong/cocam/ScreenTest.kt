package io.github.jazztong.cocam

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.jazztong.cocam.coach.Box as CoachBox
import io.github.jazztong.cocam.coach.Plan
import io.github.jazztong.cocam.coach.PoseMatch
import io.github.jazztong.cocam.coach.Posture
import io.github.jazztong.cocam.coach.Scene
import io.github.jazztong.cocam.coach.Shot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ScreenTest {
    @get:Rule
    val camera: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun clear() = closeSystemBoxes()

    @After
    fun resetDisplay() {
        device.executeShellCommand("wm size reset")
        device.executeShellCommand("wm density reset")
    }

    /** From the first screen to the camera of the app itself. */
    private fun openOwnCamera() = device.wait(Until.findObject(By.text("Use Co Cam's camera")), 20_000).click()

    @Test
    fun startsWithOneButton() {
        device.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW deny")
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                assertNotNull(device.wait(Until.findObject(By.text("Start guiding")), 20_000))
                saveScreenshot("home")
                device.findObject(By.text("Show on top of your camera")).click()
                assertTrue("settings open", device.wait(Until.gone(By.text("Start guiding")), 20_000))
                Thread.sleep(2_000)
                device.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
                // Back by itself, and on to what Android asks before it shares the screen.
                val asked = device.wait(Until.findObject(By.pkg("com.android.systemui").textContains("Co Cam")), 20_000)
                saveScreenshot("asks_for_screen")
                assertNotNull("goes on by itself", asked)
                device.pressBack()
                assertNotNull(device.wait(Until.findObject(By.text("✓ On")), 10_000))
                saveScreenshot("home_ready")
            }
        } finally {
            device.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        }
    }

    @Test
    fun takesAPhoto() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openOwnCamera()
            assertNotNull(device.wait(Until.findObject(By.desc("Take photo")), 20_000))
            assertNotNull(device.wait(Until.findObject(By.textContains("The view alone")), 20_000))
            // The emulated camera needs a moment before it can take a picture.
            Thread.sleep(5_000)
            saveScreenshot("camera")
            val before = savedPhotos()
            repeat(3) { round ->
                device.findObject(By.desc("Take photo")).click()
                assertNotNull("photo $round", device.wait(Until.findObject(By.text("Photo saved")), 30_000))
                saveScreenshot("saved")
                assertTrue("notice clears", device.wait(Until.gone(By.text("Photo saved")), 10_000))
            }
            assertNotNull(device.findObject(By.desc("Open last photo")))
            val photos = savedPhotos() - before.toSet()
            assertEquals(3, photos.size)
            photos.forEach(::assertOpens)
        }
    }

    @Test
    fun savesACopyWhenTheCameraDoesNot() = assertOpens(PhotoStore(context).save(testPhoto()))

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun savedPhotos(): List<Uri> {
        val album = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        // Android lists the screenshots of this test as pictures too.
        val ours = "${MediaStore.Images.Media.RELATIVE_PATH} = 'DCIM/CoCam/'"
        return context.contentResolver.query(album, arrayOf(MediaStore.Images.Media._ID), ours, null, null)!!.use {
            buildList { while (it.moveToNext()) add(ContentUris.withAppendedId(album, it.getLong(0))) }
        }
    }

    private fun assertOpens(uri: Uri) {
        val photo = context.contentResolver.openInputStream(uri).use(BitmapFactory::decodeStream)
        assertTrue("$uri is ${photo?.width}x${photo?.height}", photo != null && photo.width >= 480)
    }

    @Test
    fun keepsTheSignInSealed() {
        SealedVault(context).write("token")
        assertEquals("token", SealedVault(context).read())
        val stored = context.getSharedPreferences("chatgpt", Context.MODE_PRIVATE).all.values.joinToString()
        assertFalse("token" in stored)
        SealedVault(context).write("{}")
    }

    @Test
    fun explainsChatGpt() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openOwnCamera()
            device.wait(Until.findObject(By.text("More")), 20_000).click()
            val connect = device.wait(Until.findObject(By.text("Connect ChatGPT")), 10_000)
            saveScreenshot("more")
            connect.click()
            assertNotNull(device.wait(Until.findObject(By.text("Continue with ChatGPT")), 10_000))
            saveScreenshot("chatgpt")
        }
    }

    /** Turns the debug mode on by hand, and makes a report of what it kept. */
    @Test
    fun makesADebugReport() {
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openOwnCamera()
                device.wait(Until.findObject(By.text("More")), 20_000).click()
                device.wait(Until.findObject(By.text("Debug mode")), 10_000).click()
                device.wait(Until.findObject(By.text("Turn on")), 10_000).click()
                assertTrue("closes", device.wait(Until.gone(By.text("Turn on")), 10_000))
                assertTrue("is on", DebugLog.on)
                // Long enough for the camera to be looked at.
                Thread.sleep(8_000)
                DebugLog.note("signed in with token=abc123 as someone@example.com")
                DebugLog.show(testPhoto(), "A test photo")
                device.findObject(By.text("Debug mode")).click()
                assertNotNull(device.wait(Until.findObject(By.text("Send report")), 10_000))
                saveScreenshot("debug_mode")

                val done = CountDownLatch(1)
                var report: Uri? = null
                scenario.onActivity {
                    DebugReport.save(it) { file ->
                        report = file
                        done.countDown()
                    }
                }
                assertTrue("in time", done.await(60, TimeUnit.SECONDS))
                context.contentResolver.openFileDescriptor(report!!, "r")!!.use { file ->
                    PdfRenderer(file).use { pdf ->
                        for (at in 0 until pdf.pageCount) pdf.openPage(at).use { page ->
                            val picture = createBitmap(page.width * 2, page.height * 2)
                            picture.eraseColor(android.graphics.Color.WHITE)
                            page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            savePicture("report_$at", picture)
                        }
                    }
                }
                context.contentResolver.delete(report!!, null, null)

                val read = CountDownLatch(1)
                DebugLog.read { lines, _, pictures ->
                    val log = lines.joinToString("\n")
                    kept = Triple(log, pictures.size, pictures.joinToString("\n") { it.caption })
                    read.countDown()
                }
                assertTrue(read.await(10, TimeUnit.SECONDS))
                val (log, pictures, captions) = kept
                assertTrue("notes the advice: $log", "scene" in log && "own camera" in log)
                assertFalse("no secrets: $log", "abc123" in log || "example.com" in log)
                assertTrue("keeps the view too, but has $pictures", pictures >= 2)
                assertTrue(captions, "A test photo" in captions)
                device.findObject(By.text("Turn off and delete")).click()
                assertTrue("closes", device.wait(Until.gone(By.text("Turn off and delete")), 10_000))
                Thread.sleep(500)
                assertFalse("deletes everything", File(context.filesDir, "debug").exists())
            }
        } finally {
            DebugLog.turn(context, false)
        }
    }

    private var kept = Triple("", 0, "")

    /** A camera app that does not turn, held sideways with the top of the phone to the left or to the right. */
    @Test
    fun guidesSideways() {
        for ((turn, menu) in listOf(0 to true, 90 to false, 270 to false, 90 to true)) {
            val upright = testPhoto()
            val lying = Bitmap.createBitmap(
                upright, 0, 0, upright.width, upright.height, Matrix().apply { postRotate(-turn.toFloat()) }, true,
            )
            val people = detectPeople(lying, turn)
            assertTrue("sees them", people.faces.isNotEmpty() && people.body != null)
            val advice = coachPhoto(people, upright.width.toFloat() / upright.height, Shot.HALF_BODY)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.setContent {
                        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                            val height = maxWidth * lying.height / lying.width
                            Image(
                                lying.asImageBitmap(), null,
                                Modifier.offset(y = 116.dp).size(maxWidth, height), contentScale = ContentScale.FillBounds,
                            )
                            ScreenGuide(ScreenAdvice(advice, 0f, CoachBox(0f, 116.dp / maxHeight, 1f, (116.dp + height) / maxHeight), turn))
                            Box(Modifier.offset(y = 34.dp)) {
                                val settings = CameraSettings(ControlState.NOT_ALLOWED) {}
                                GuideCard(advice, turn, Shot.AUTO, 2f, settings, ChatGpt.get(context), true, menu, GuideActions())
                            }
                        }
                    }
                }
                Thread.sleep(1_500)
                saveScreenshot(if (menu) "menu_$turn" else "sideways_$turn")
            }
        }
    }

    /** Someone is in the picture, and a sample person takes their place. */
    @Test
    fun previewsThePhoto() {
        val photo = testPhoto()
        val people = detectPeople(photo)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (shot in listOf(Shot.HALF_BODY, Shot.FULL_BODY)) {
                val advice = coachPhoto(people, photo.width.toFloat() / photo.height, shot)
                val sample = Sample(samplePhoto(photo, advice)!!, advice)
                scenario.onActivity { it.setContent { CoCamTheme { SampleScreen(sample) {} } } }
                Thread.sleep(1_500)
                saveScreenshot("sample_${shot.name.lowercase()}")
            }
        }
    }

    @Test
    fun saysWhatChatGptIsDoing() {
        val photo = testPhoto()
        val sample = Sample(photo, coachPhoto(detectPeople(photo), 0.75f, Shot.HALF_BODY), byChatGpt = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    CoCamTheme {
                        FlowRow(Modifier.padding(top = 60.dp)) {
                            ChatGptStatus.entries.forEach { status -> ChatGptLine(status, Modifier.padding(8.dp)) {} }
                            SampleThumb(sample, Modifier.size(120.dp, 160.dp)) {}
                        }
                    }
                }
            }
            assertNotNull(device.wait(Until.findObject(By.textStartsWith("ChatGPT is drawing… 3")), 20_000))
            assertNotNull(device.findObject(By.text("ChatGPT failed · tap to see why")))
            saveScreenshot("chatgpt_status")
        }
    }

    @Test
    fun opensThePreview() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openOwnCamera()
            assertNotNull(device.wait(Until.findObject(By.textContains("The view alone")), 20_000))
            clickSteadily(By.desc("The best shot"))
            assertNotNull("preview opens", device.wait(Until.findObject(By.text("Tap to go back")), 10_000))
            saveScreenshot("sample_camera")
            clickSteadily(By.text("Tap to go back"))
            assertTrue("preview closes", device.wait(Until.gone(By.text("Tap to go back")), 10_000))
        }
    }

    @Test
    fun postures() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    FlowRow(Modifier.fillMaxSize().background(Color(0xFF6D8FA8)).padding(top = 60.dp)) {
                        for (posture in Posture.entries) {
                            PoseFigure(PoseMatch(posture.pose, emptyMap()), Modifier.size(100.dp, 170.dp))
                        }
                    }
                }
            }
            Thread.sleep(1_500)
            saveScreenshot("postures")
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
                saveScreenshot("${name}_${shot.name.lowercase()}")
            }
            for ((shot, scene) in listOf(Shot.AUTO to Scene.GARDEN, Shot.HALF_BODY to Scene.INDOOR)) {
                val advice = coachPhoto(People(null, emptyList()), 0.75f, shot, plan = Plan(scene, sideX = 2f / 3))
                scenario.onActivity {
                    it.setContent {
                        CoCamTheme {
                            CameraLayout(
                                CameraState(advice, 0f, 0.75f, zoom = 1f, zoomRange = 0.6f..10f, shot = shot),
                                CameraActions(),
                            ) { Box(Modifier.fillMaxSize().background(Color(0xFF6D8FA8))) }
                        }
                    }
                }
                Thread.sleep(1_500)
                saveScreenshot("${name}_empty_${scene.name.lowercase()}")
            }
        }
    }
}

/** Tests normally switch accessibility services off, and one of them is under test. */
val automation: UiAutomation
    get() {
        val flags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        Configurator.getInstance().uiAutomationFlags = flags
        return InstrumentationRegistry.getInstrumentation().getUiAutomation(flags)
    }

/** The emulator reports its own slow apps in a box that covers ours. */
fun closeSystemBoxes() {
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    device.findObject(By.res("android:id/aerr_close"))?.click()
}

fun saveScreenshot(name: String) {
    savePicture(name, automation.takeScreenshot() ?: return)
}

fun savePicture(name: String, picture: Bitmap) {
    val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
    File(folder).mkdirs()
    File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

fun saveText(name: String, lines: List<String>) {
    val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
    File(folder).mkdirs()
    File(folder, name).writeText(lines.joinToString("\n"))
}

/** What every thread of the app is doing, and the end of the phone's log, to find out why something hangs. */
fun saveState(name: String) {
    val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
    val threads = Thread.getAllStackTraces().entries.joinToString("\n\n") { (thread, stack) ->
        "${thread.name} ${thread.state}\n" + stack.joinToString("\n") { "    $it" }
    }
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    File(folder).mkdirs()
    File(folder, "$name.txt").writeText(threads + "\n\n" + device.executeShellCommand("logcat -d -t 1500"))
}

/** Clicks something on a screen that redraws all the time, where what was found can be gone a moment later. */
fun clickSteadily(selector: BySelector) {
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    repeat(10) {
        try {
            device.findObject(selector)?.let { return it.click() }
        } catch (_: StaleObjectException) {
            // Look again.
        }
        Thread.sleep(300)
    }
    throw AssertionError("cannot click $selector")
}
