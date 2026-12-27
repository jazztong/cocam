package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Frame
import io.github.jazztong.cocam.coach.Light
import io.github.jazztong.cocam.coach.Move
import io.github.jazztong.cocam.coach.Plan
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.Someone
import io.github.jazztong.cocam.coach.focalOverHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

fun testPhoto(): Bitmap =
    InstrumentationRegistry.getInstrumentation().context.assets.open("astronaut.jpg").use(BitmapFactory::decodeStream)

fun detectPeople(photo: Bitmap, turn: Int = 0): People {
    val executor = Executors.newSingleThreadExecutor()
    val upright = if (turn == 0) photo else
        Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
    return PersonDetector(InstrumentationRegistry.getInstrumentation().targetContext, executor).use {
        Tasks.await(it.detect(InputImage.fromBitmap(photo, turn), upright::at), 60, TimeUnit.SECONDS)
    }
}

fun coachPhoto(people: People, aspect: Float, shot: Shot, rollDeg: Float = 0f, plan: Plan = Plan()): Advice {
    val coach = Coach()
    return (0L..1000L step 50).map {
        coach.advise(
            Frame(
                timeMs = it, aspect = aspect, focal = focalOverHeight(23f, aspect) * 2, zoom = 2f, maxZoom = 10f,
                rollDeg = rollDeg, pitchDeg = 0f, body = people.body, faces = people.faces, light = Light(140f, 120f),
            ),
            shot,
            plan,
        )
    }.last()
}

/** The color at a place in the picture, from 0 to 1. */
fun Bitmap.at(x: Float, y: Float) = getPixel((x * width).toInt(), (y * height).toInt())

/** Runs the real models on a real photo. */
@RunWith(AndroidJUnit4::class)
class PersonDetectorTest {
    @Test
    fun findsTheAstronaut() {
        val photo = testPhoto()
        val people = detectPeople(photo)

        assertEquals(1, people.faces.size)
        val face = people.faces.single()
        assertTrue("face at ${face.box}", face.box.centerX in 0.4f..0.6f && face.box.centerY in 0.1f..0.35f)
        assertTrue("eyes ${face.eyesOpen}", face.eyesOpen!! > 0.5f)

        val everyone = people.everyone.single()
        assertTrue("person at $everyone", everyone.sure > 0.6f && everyone.box.height > 0.8f)

        assertTrue("labels ${people.labels}", !people.labels.isNullOrEmpty())

        val body = people.body
        assertNotNull(body)
        assertTrue("sides", body!!.left!!.shoulder.x < body.right!!.shoulder.x)
        assertTrue("eyes ${body.eye} inside ${face.box}", body.eye.y in face.box.top..face.box.bottom)
        assertTrue("shoulders ${body.shoulder} below the face", body.shoulder.y > face.box.centerY)

        val advice = coachPhoto(people, photo.width.toFloat() / photo.height, Shot.FULL_BODY)
        // Only her upper body is in the picture, so a full body shot needs more distance.
        assertEquals(Move.STEP_BACK, advice.instruction.move)
        assertNotEquals(Shot.FULL_BODY, coachPhoto(people, 0.75f, Shot.AUTO).shot)
    }

    /** What each part takes, to know where a cooler phone can come from. */
    @Test
    fun costs() {
        val photo = testPhoto()
        val image = InputImage.fromBitmap(photo, 0)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val people = listOf(0.25f, 0.75f).map { Someone(Box(it - 0.2f, 0f, it + 0.2f, 1f), 0.9f) }
        val lines = mutableListOf("milliseconds, and processor time of all threads")
        fun time(name: String, what: () -> Unit) {
            repeat(3) { what() }
            val cpu = Process.getElapsedCpuTime()
            val start = SystemClock.elapsedRealtime()
            repeat(ROUNDS) { what() }
            lines += "%-14s %4d %4d".format(name, (SystemClock.elapsedRealtime() - start) / ROUNDS, (Process.getElapsedCpuTime() - cpu) / ROUNDS)
        }
        var sum = 0
        time("reading colors") { for (y in 0 until 448) for (x in 0 until 448) sum += photo.at(x / 448f, y / 448f) }
        PeopleFinder(context).use { time("everyone") { it.find(0.75f, photo::at) } }
        StanceFinder(context).use { finder ->
            var now = 0L
            time("two stances") { now += 1000; finder.add(people, 0.75f, now, photo::at) }
        }
        PoseDetection.getClient(PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build())
            .use { time("body") { Tasks.await(it.process(image)) } }
        FaceDetection.getClient(
            FaceDetectorOptions.Builder().setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).setMinFaceSize(0.03f).build(),
        ).use { time("faces") { Tasks.await(it.process(image)) } }
        ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS).use { time("place") { Tasks.await(it.process(image)) } }
        assertNotEquals(0, sum)
        saveText("costs.txt", lines)
    }

    private companion object {
        const val ROUNDS = 10
    }
}
