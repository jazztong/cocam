package io.github.jazztong.picturetest

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws one whole picture with the real model, on the processor of the build machine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PainterTest {
    @Test
    fun drawsAPersonIntoThePhoto() {
        val files = ModelFiles(File("build/model")).apply { fetch { _, _ -> } }
        val photo = square(BitmapFactory.decodeFile(files.photo.path))
        val drawing = Painter(RuntimeEnvironment.getApplication(), files, Chip.PROCESSOR, ::println).use {
            it.draw(photo, "man_right", seed = 42, ::println)
        }
        println(drawing.seconds)
        val out = File("build/drawn").apply { mkdirs() }
        File(out, "drawn.png").outputStream().use { drawing.picture.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // The sky at the top left stays, and somebody new stands on the right.
        fun change(left: Int, top: Int): Double {
            var sum = 0L
            for (x in left until left + 200) for (y in top until top + 200) {
                val before = photo.getPixel(x, y)
                val after = drawing.picture.getPixel(x, y)
                for (shift in listOf(0, 8, 16)) sum += abs((before shr shift and 0xff) - (after shr shift and 0xff))
            }
            return sum / (200.0 * 200 * 3)
        }
        val sky = change(100, 50)
        val person = change(720, 400)
        println("Changed by $sky in the sky and by $person on the right")
        assertTrue("The sky changed by $sky", sky < 40)
        assertTrue("Nobody was drawn: $person", person > sky)
    }
}
