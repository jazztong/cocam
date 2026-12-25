package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.get
import androidx.core.graphics.scale
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Arrangement
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Brightness
import io.github.jazztong.cocam.coach.CameraMode
import io.github.jazztong.cocam.coach.Scene
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.Stance
import io.github.jazztong.cocam.coach.Sunset
import io.github.jazztong.cocam.coach.Thing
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
        val names = names()
        val lines = mutableListOf<String>()
        val wrong = mutableListOf<String>()
        for (name in names) {
            val photo = load(name)
            val upright = if (photo.width > photo.height) photo.upright() else null
            for ((what, picture) in listOfNotNull(name to photo, upright?.let { "$name upright" to it })) {
                val advice = PersonDetector(context, executor).use { look(Guide(23f, drawsOnPicture = false), it, picture, 0L) }
                lines += describe(what, advice) + "\n  " + dump(picture)
                // Cut to a tall picture, the people can be out of it.
                if (what == name) wrong += faults(name, picture, advice)
            }
        }
        save("samples.txt", lines)
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** The same guide goes from one place to the next, as on a day out. */
    @Test
    fun followsWhenThePlaceChanges() {
        val names = names()
        val day = listOf(
            "empty_beach", "person_suit", "group_three_friends", "empty_night_street", "person_skier", "empty_sunset",
            "empty_cake", "person_phone", "empty_mountain", "group_sofa", "empty_bedroom",
        ).map { "$it.jpg" }
        assumeTrue("not all photos", names.containsAll(day))
        val guide = Guide(23f, drawsOnPicture = false)
        val lines = mutableListOf<String>()
        val wrong = mutableListOf<String>()
        PersonDetector(context, executor).use { detector ->
            for ((i, name) in day.withIndex()) {
                val photo = load(name)
                val advice = look(guide, detector, photo, i * ROUNDS * ROUND_MS)
                lines += describe(name, advice)
                wrong += faults(name, photo, advice)
            }
        }
        save("sequence.txt", lines)
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val executor = Executors.newSingleThreadExecutor()

    private fun names() = assets.list("samples").orEmpty().sorted().also { assumeTrue("no sample photos", it.isNotEmpty()) }

    private fun faults(name: String, photo: Bitmap, advice: Advice): List<String> {
        fun wrongly(what: String, now: Any?, wanted: Any?) = "$name $what is $now, not $wanted".takeIf { now != wanted }
        val right = when (name.substringBefore('_')) {
            "empty" -> advice.shot == Shot.VIEW && advice.withPerson == null
            "person" -> advice.subject != null && advice.shot != Shot.GROUP
            "group" -> advice.shot == Shot.GROUP && advice.subject != null
            else -> true
        }
        return listOfNotNull(
            describe(name, advice).takeIf { !right },
            "$name sunset=${advice.sunset}".takeIf { advice.shot == Shot.VIEW && advice.sunset != ("sunset" in name) },
            if ("night" in name) wrongly("mode", advice.mode, CameraMode.NIGHT) else null,
            scenes[name.removeSuffix(".jpg")]?.let { wrongly("scene", advice.scene, it) },
            stances[name.removeSuffix(".jpg")]?.takeIf { advice.shot != Shot.GROUP }?.let { wrongly("stance", advice.stance, it) },
            "$name is posed for another stance: ${advice.posture}".takeIf { advice.stance?.let { it !in (advice.posture?.stances ?: setOf(it)) } == true },
            "$name cuts through the legs".takeIf { advice.stance?.seated == true && advice.shot in listOf(Shot.HALF_BODY, Shot.FULL_BODY, Shot.SCENIC) },
            arrangements[name.removeSuffix(".jpg")]?.let { right -> "$name comes together as ${advice.arrangement}".takeIf { advice.arrangement !in right } },
            if (name.startsWith("empty")) wrongly("thing", advice.thing, things[name.removeSuffix(".jpg")]) else null,
            "$name poses someone who looks away".takeIf { name.startsWith("back") && (advice.subject == null || !advice.candid) },
            "$name has no preview".takeIf { samplePhoto(photo, advice) == null },
        )
    }

    private fun describe(name: String, advice: Advice) =
        "$name ${advice.scene} ${advice.shot} ${advice.mode} ${advice.instruction.move} " +
            "light=${advice.lightTip} thing=${advice.thing} candid=${advice.candid} sunset=${advice.sunset} zoom=${advice.zoom} " +
            "subject=${advice.subject.short()} target=${(advice.withPerson ?: advice).target.short()} " +
            "with=${advice.withPerson?.shot} ${(advice.withPerson ?: advice).posture} " +
            "stance=${advice.stance} slumped=${advice.slumped} apart=${advice.headsApart} hidden=${advice.facesHidden} together=${advice.arrangement} family=${advice.family}"

    private fun save(name: String, lines: List<String>) {
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let {
            File(it).mkdirs()
            File(it, name).writeText(lines.joinToString("\n"))
        }
    }

    /** The middle of a wide picture, as the phone sees it when held upright. */
    private fun Bitmap.upright(): Bitmap {
        val wide = height * 3 / 4
        return Bitmap.createBitmap(this, (width - wide).coerceAtLeast(0) / 2, 0, minOf(wide, width), height)
    }

    /** What the detectors saw, to find out why the advice is what it is. */
    private fun dump(photo: Bitmap): String {
        val image = InputImage.fromBitmap(photo, 0)
        val poses = PoseDetection.getClient(
            PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE).build(),
        )
        val pose = poses.use { Tasks.await(it.process(image), 60, TimeUnit.SECONDS) }
        val people = PersonDetector(context, executor).use { Tasks.await(it.detect(image, photo::at), 60, TimeUnit.SECONDS) }
        val faces = people.faces.joinToString(";") { "%s,%.0f,%.2f".format(it.box.short(), it.yawDeg, it.eyesOpen ?: -1f) }
        val marks = pose.allPoseLandmarks.joinToString(";") {
            "%.3f,%.3f,%.2f".format(it.position.x / photo.width, it.position.y / photo.height, it.inFrameLikelihood)
        }
        val all = people.everyone.joinToString(";") { "%s,%.2f,%s".format(it.box.short(), it.sure, it.stance) }
        return "faces=$faces|labels=${people.labels}|pose=$marks|all=$all"
    }

    private fun Box?.short() = this?.run { "%.2f,%.2f,%.2f,%.2f".format(left, top, right, bottom) }

    private fun load(name: String): Bitmap {
        val photo = assets.open("samples/$name").use(BitmapFactory::decodeStream)
        val scale = 1000f / max(photo.width, photo.height)
        return photo.scale((photo.width * scale).roundToInt(), (photo.height * scale).roundToInt())
    }

    /** Holds the camera still on the photo for a few seconds. */
    private fun look(guide: Guide, detector: PersonDetector, photo: Bitmap, startMs: Long): Advice {
        val picture = brightnessOf(photo)
        val sunset = Sunset.find { x, y -> photo[(x * photo.width).toInt(), (y * photo.height).toInt()] }
        val aspect = photo.width.toFloat() / photo.height
        val image = InputImage.fromBitmap(photo, 0)
        // The picture stays the same, and so does what is found in it after a few looks.
        val looks = (0 until LOOKS).map { Tasks.await(detector.detect(image, photo::at), 60, TimeUnit.SECONDS) }
        val labels = looks.lastOrNull { it.labels != null }?.labels
        return (0 until ROUNDS).map {
            val people = looks[minOf(it, LOOKS - 1)].copy(labels = labels?.takeIf { _ -> it % 4 == 0 })
            guide.advise(people, picture, sunset, Tilt(0f, 0f), startMs + it * ROUND_MS, aspect, zoom = 1f, maxZoom = 3f)
        }.last()
    }

    private fun brightnessOf(photo: Bitmap): Brightness {
        val pixels = IntArray(photo.width * photo.height)
        photo.getPixels(pixels, 0, photo.width, 0, 0, photo.width, photo.height)
        val green = ByteArray(pixels.size) { (pixels[it] shr 8).toByte() }
        return Brightness.fromLuma(ByteBuffer.wrap(green), photo.width, photo.height, photo.width, 1, 0)
    }
    private companion object {
        val scenes = mapOf(
            "empty_beach" to Scene.SCENERY, "empty_mountain" to Scene.SCENERY, "empty_jetty" to Scene.SCENERY,
            "empty_road" to Scene.CITY, "empty_church" to Scene.CITY, "empty_avenue" to Scene.CITY,
            "empty_forest" to Scene.GARDEN, "empty_sunflower" to Scene.GARDEN,
            "empty_bedroom" to Scene.INDOOR, "empty_kitchen" to Scene.INDOOR, "empty_corridor" to Scene.INDOOR,
            "empty_lobby" to Scene.INDOOR, "empty_dark_classroom" to Scene.INDOOR,
            "empty_cake" to Scene.MEAL, "empty_melon" to Scene.MEAL,
        )
        val stances = mapOf(
            "person_child_on_a_bike" to Stance.SITTING, "other_wheelchairs" to Stance.SITTING,
            "person_on_a_block" to Stance.LOW, "person_soles_together" to Stance.LOW, "person_legs_folded" to Stance.LOW,
            "person_leaning_on_a_truck" to Stance.LEANING,
        )
        val standing = setOf(Arrangement.CLOSE_THE_GAPS, Arrangement.TWO_ROWS)
        val arrangements = mapOf(
            "group_two_on_chairs" to setOf(Arrangement.LEAN_IN), "group_children_in_a_row" to setOf(Arrangement.LEAN_IN),
            "group_cafe" to setOf(Arrangement.LEAN_IN), "group_older_couple" to setOf(Arrangement.LEAN_IN),
            "group_family_with_a_baby" to setOf(Arrangement.AROUND_THE_CHILD, Arrangement.LEAN_IN),
            "group_family_on_the_beach" to setOf(Arrangement.CHEEK_TO_CHEEK, Arrangement.AROUND_THE_CHILD, Arrangement.LEAN_IN),
            "group_three_friends" to standing, "group_three_walking" to standing, "group_five_on_stage" to standing,
        )
        val things = mapOf(
            "empty_cake" to Thing.FOOD, "empty_melon" to Thing.FOOD, "empty_two_fruits" to Thing.FOOD,
            "empty_pink_flowers" to Thing.FLOWER, "empty_sunflower" to Thing.FLOWER, "empty_sunflower_field" to Thing.FLOWER,
            "empty_dog_face" to Thing.PET, "empty_dog_and_bike" to Thing.PET,
        )
        const val LOOKS = 6
        const val ROUNDS = 25
        const val ROUND_MS = 150L
    }
}
