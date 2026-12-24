package io.github.jazztong.picturetest

import android.graphics.Bitmap
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The way to the first step as on a phone: fetch the model, find a chip that works, load it and start to draw. The
 * emulator needs far too long for a whole picture, so PainterTest draws that one.
 */
@RunWith(AndroidJUnit4::class)
class PictureTest {
    @Test
    fun startsToDraw() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val out = File(InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")!!)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun <T> read(block: (MainActivity) -> T): T {
                var value: T? = null
                scenario.onActivity { value = block(it) }
                @Suppress("UNCHECKED_CAST")
                return value as T
            }
            fun shoot(name: String) = instrumentation.uiAutomation.takeScreenshot()?.let { picture ->
                File(out, name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            shoot("start.png")
            read { it.findViewById<Button>(R.id.start).performClick() }
            val end = System.currentTimeMillis() + 15 * 60_000
            var last = ""
            while (System.currentTimeMillis() < end) {
                Thread.sleep(3_000)
                val now = read { it.findViewById<TextView>(R.id.status).text.toString() }
                if (now != last) println("PictureTest: $now")
                last = now
                if ("Drawing, step" in now || read { it.findViewById<Button>(R.id.start).isEnabled }) break
            }
            shoot("done.png")
            File(out, "status.txt").writeText(last)
            assertTrue(last, "Drawing, step" in last)
        }
    }
}
