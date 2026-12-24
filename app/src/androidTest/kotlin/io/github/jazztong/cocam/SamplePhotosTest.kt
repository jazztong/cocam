package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.get
import androidx.core.graphics.scale
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Brightness
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.Sunset
import io.github.jazztong.cocam.coach.Tilt
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The whole guide on photos of real places and people. `tools/sample-photos.sh` fetches them; they belong to others, so
 * they are not in this repository. The name of a file starts with what is in it.
 */
@RunWith(AndroidJUnit4::class)
class SamplePhotosTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    @Test
    fun guidesOnSamplePhotos() {
        val names = assets.list("samples").orEmpty().sorted()
        assumeTrue("no sample photos", names.isNotEmpty())
        val lines = mutableListOf<String>()
        val wrong = mutableListOf<String>()
        for (name in names) {
            val photo = load(name)
            val advice = guide(photo)
            val right = when (name.substringBefore('_')) {
                "empty" -> advice.shot == Shot.VIEW && advice.withPerson == null
                "person" -> advice.subject != null && advice.shot != Shot.GROUP
                "group" -> advice.shot == Shot.GROUP && advice.subject != null
                else -> true
            }
            // Only one of them was taken at sunset.
            if (advice.shot == Shot.VIEW && advice.sunset != ("sunset" in name)) wrong += "$name sunset=${advice.sunset}"
            if (samplePhoto(photo, advice) == null) wrong += "$name has no preview"
            val line = "$name ${advice.scene} ${advice.shot} ${advice.mode} ${advice.instruction.move} " +
                "subject=${advice.subject.short()} target=${(advice.withPerson ?: advice).target.short()} " +
                "with=${advice.withPerson?.shot} ${(advice.withPerson ?: advice).posture}"
            lines += line
            if (!right) wrong += line
        }
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let {
            File(it).mkdirs()
            File(it, "samples.txt").writeText(lines.joinToString("\n"))
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    private fun Box?.short() = this?.run { "%.2f,%.2f,%.2f,%.2f".format(left, top, right, bottom) }

    private fun load(name: String): Bitmap {
        val photo = assets.open("samples/$name").use(BitmapFactory::decodeStream)
        val scale = 1000f / max(photo.width, photo.height)
        return photo.scale((photo.width * scale).roundToInt(), (photo.height * scale).roundToInt())
    }

    /** Holds the camera still on the photo for a few seconds. */
    private fun guide(photo: Bitmap): Advice {
        val guide = Guide(23f, drawsOnPicture = false)
        val picture = brightnessOf(photo)
        val sunset = Sunset.find { x, y -> photo[(x * photo.width).toInt(), (y * photo.height).toInt()] }
        val aspect = photo.width.toFloat() / photo.height
        val executor = Executors.newSingleThreadExecutor()
        return PersonDetector(executor).use { detector ->
            (0 until 25).map {
                val people = Tasks.await(detector.detect(InputImage.fromBitmap(photo, 0)), 60, TimeUnit.SECONDS)
                guide.advise(people, picture, sunset, Tilt(0f, 0f), it * 150L, aspect, zoom = 1f, maxZoom = 3f)
            }.last()
        }
    }

    private fun brightnessOf(photo: Bitmap): Brightness {
        val pixels = IntArray(photo.width * photo.height)
        photo.getPixels(pixels, 0, photo.width, 0, 0, photo.width, photo.height)
        val green = ByteArray(pixels.size) { (pixels[it] shr 8).toByte() }
        return Brightness.fromLuma(ByteBuffer.wrap(green), photo.width, photo.height, photo.width, 1, 0)
    }
}
