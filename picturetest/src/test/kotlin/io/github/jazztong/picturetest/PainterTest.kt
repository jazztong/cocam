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
        val drawing = Painter(RuntimeEnvironment.getApplication(), files, Setup(Chip.PROCESSOR, 768), ::println).use {
            it.draw(photo, "man_right", steps = 2, seed = 7, ::println)
        }
        println(drawing.seconds)
        val small = Bitmap.createScaledBitmap(photo, 768, 768, true)
        val out = File("build/drawn").apply { mkdirs() }
        File(out, "drawn.png").outputStream().use { drawing.picture.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // The sky at the top left stays much the same, though the clouds move, and somebody new stands on the right.
        fun change(left: Int, top: Int): Double {
            var sum = 0L
            for (x in left until left + 150) for (y in top until top + 150) {
                val before = small.getPixel(x, y)
                val after = drawing.picture.getPixel(x, y)
                for (shift in listOf(0, 8, 16)) sum += abs((before shr shift and 0xff) - (after shr shift and 0xff))
            }
            return sum / (150.0 * 150 * 3)
        }
        val sky = change(75, 40)
        val person = change(540, 300)
        println("Changed by $sky in the sky and by $person on the right")
        assertTrue("The sky changed by $sky", sky < 80)
        assertTrue("Nobody was drawn: $person", person > sky)
    }
}
