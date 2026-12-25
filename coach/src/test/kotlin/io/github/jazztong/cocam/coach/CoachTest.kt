package io.github.jazztong.cocam.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Projects a standing 1.7 m adult through a pinhole camera, so the tests speak in metres and degrees. */
private data class View(
    val distance: Float,
    val lensHeight: Float,
    val pitch: Float = 0f,
    val roll: Float = 0f,
    val sideways: Float = 0f,
    val zoom: Float = 2f,
    val maxZoom: Float = 10f,
    val yaw: Float = 0f,
    val eyesOpen: Float = 1f,
    val light: Light? = Light(120f, 120f),
    val pose: Pose? = null,
) {
    private val aspect = 3f / 4
    private val focal = focalOverHeight(23f, aspect) * zoom

    private fun project(x: Float, height: Float): Pt {
        val p = pitch * PI.toFloat() / 180
        val up = height - lensHeight
        val depth = distance * cos(p) + up * sin(p)
        val rise = up * cos(p) - distance * sin(p)
        return Pt(0.5f + focal * (sideways + x) / depth / aspect, 0.5f - focal * rise / depth)
    }

    private fun visible(p: Pt) = p.takeIf { it.x in 0f..1f && it.y in 0f..1f }

    fun frame(time: Long): Frame {
        val eye = project(0f, 1.59f)
        val shoulder = project(0f, 1.39f)
        val torsoM = 0.49f
        fun limbs(side: Side?) = side?.map { project(it.x * torsoM, 1.39f - it.y * torsoM) }
        val face = Box(project(-0.08f, 1.5f).x, project(0f, 1.66f).y, project(0.08f, 1.5f).x, project(0f, 1.46f).y)
        return Frame(
            timeMs = time, aspect = aspect, focal = focal, rollDeg = roll, pitchDeg = pitch,
            body = Body(
                eye, shoulder, 0.35f * focal / distance,
                visible(project(0f, 0.9f)), visible(project(0f, 0.07f)),
                limbs(pose?.left), limbs(pose?.right),
            ),
            faces = listOf(Face(face, yaw, eyesOpen)),
            light = light, zoom = zoom, maxZoom = maxZoom,
        )
    }
}

class CoachTest {
    private fun advise(scene: View, shot: Shot, plan: Plan = Plan()): Advice {
        val coach = Coach()
        return (0L..1000L step 50).map { coach.advise(scene.frame(it), shot, plan) }.last()
    }

    private fun move(scene: View, shot: Shot) = advise(scene, shot).instruction.move

    private val goodFull = View(distance = 2.8f, lensHeight = 1.0f, pitch = -3f)
    private val goodHalf = View(distance = 1.55f, lensHeight = 1.24f)
    private val goodClose = View(distance = 1.38f, lensHeight = 1.59f, pitch = -7f, zoom = 3f)

    @Test fun `well placed photographer is told to shoot`() {
        assertEquals(Move.SHOOT, move(goodFull, Shot.FULL_BODY))
        assertEquals(Move.SHOOT, move(goodHalf, Shot.HALF_BODY))
        assertEquals(Move.SHOOT, move(goodClose, Shot.CLOSE_UP))
        assertEquals(Check.entries.toSet(), advise(goodFull, Shot.FULL_BODY).passed)
    }

    @Test fun `steps are in real distance`() {
        val far = advise(goodFull.copy(distance = 5f), Shot.FULL_BODY).instruction
        assertEquals(Move.STEP_CLOSER, far.move)
        assertEquals(3f, far.amount)
        val near = advise(goodFull.copy(distance = 1.4f), Shot.FULL_BODY).instruction
        assertEquals(Move.STEP_BACK, near.move)
        assertEquals(2f, near.amount)
    }

    @Test fun `standing eye level is too high for a full body shot`() {
        // The most common mistake: phone at eye level, tilted down to fit the feet in.
        val advice = advise(goodFull.copy(lensHeight = 1.6f, pitch = -14f), Shot.FULL_BODY).instruction
        assertEquals(Move.LOWER_PHONE, advice.move)
        assertEquals(60f, advice.amount, 10f)
    }

    @Test fun `phone held too low is raised, whatever the tilt`() {
        assertEquals(Move.RAISE_PHONE, move(goodClose.copy(lensHeight = 1.25f, pitch = 7f), Shot.CLOSE_UP))
        assertEquals(Move.RAISE_PHONE, move(goodClose.copy(lensHeight = 1.25f, pitch = 3f), Shot.CLOSE_UP))
    }

    @Test fun `aim follows the person`() {
        assertEquals(Move.AIM_RIGHT, move(goodFull.copy(sideways = 0.3f), Shot.FULL_BODY))
        assertEquals(Move.AIM_LEFT, move(goodFull.copy(sideways = -0.3f), Shot.FULL_BODY))
        assertEquals(Move.AIM_DOWN, move(goodFull.copy(pitch = 6f), Shot.FULL_BODY))
        assertEquals(Move.AIM_UP, move(goodFull.copy(pitch = -9f), Shot.FULL_BODY))
    }

    @Test fun `crooked phone is levelled`() {
        assertEquals(Move.ROTATE_CLOCKWISE, move(goodFull.copy(roll = 6f), Shot.FULL_BODY))
        assertEquals(Move.ROTATE_COUNTERCLOCKWISE, move(goodFull.copy(roll = -6f), Shot.FULL_BODY))
    }

    @Test fun `close up at 1x asks for zoom instead of a face stretched by the wide lens`() {
        val scene = goodClose.copy(zoom = 1f, distance = 0.6f)
        val zoom = advise(scene, Shot.CLOSE_UP).instruction
        assertEquals(Instruction(Move.ZOOM_IN, 3f), zoom)
        // Without a longer lens there is nothing better to offer.
        assertFalse(move(scene.copy(maxZoom = 1f), Shot.CLOSE_UP) == Move.ZOOM_IN)
    }

    @Test fun `auto picks the shot from how large the person is`() {
        assertEquals(Shot.FULL_BODY, advise(goodFull, Shot.AUTO).shot)
        assertEquals(Shot.HALF_BODY, advise(goodHalf, Shot.AUTO).shot)
        assertEquals(Shot.CLOSE_UP, advise(goodClose, Shot.AUTO).shot)
    }

    @Test fun `off centre plans put the person on their side`() {
        val right = advise(goodFull, Shot.FULL_BODY, Plan(Scene.CITY, sideX = 2f / 3))
        assertEquals(2f / 3, right.target!!.centerX, 0.01f)
        assertEquals(Move.AIM_LEFT, right.instruction.move)
        assertEquals("faces stay in the middle", 0.5f, advise(goodClose, Shot.CLOSE_UP, Plan(Scene.CITY)).target!!.centerX, 0.01f)
    }

    @Test fun `scenery keeps the person small`() {
        val advice = advise(goodFull, Shot.AUTO, Plan(Scene.SCENERY, sideX = 0.5f))
        assertEquals(Shot.SCENIC, advice.shot)
        assertEquals(Move.STEP_BACK, advice.instruction.move)
        assertEquals("a face is still a portrait", Shot.CLOSE_UP, advise(goodClose, Shot.AUTO, Plan(Scene.SCENERY)).shot)
    }

    @Test fun `a zoom set by the app does not change the shot`() {
        val near = goodHalf.copy(zoom = 4f).frame(0)
        assertEquals(Shot.CLOSE_UP, Coach().advise(near).shot)
        assertEquals(Shot.HALF_BODY, Coach().advise(near.copy(chosenZoom = 2f)).shot)
    }

    @Test fun `a chosen shot of a person shows where to stand`() {
        val empty = goodFull.frame(0).copy(body = null, faces = emptyList())
        val advice = Coach().advise(empty, Shot.SCENIC, Plan(Scene.SCENERY, sideX = 2f / 3))
        assertEquals(Move.STAND_HERE, advice.instruction.move)
        assertEquals(2f / 3, advice.target!!.centerX, 0.01f)
        assertEquals(Posture.WALKING, advice.posture)
        assertNull("a face needs no pose", Coach().advise(empty, Shot.CLOSE_UP).pose)
        val turns = (0..1).map { Coach().advise(empty, Shot.FULL_BODY, poseTurn = it).posture }
        assertFalse(turns[0] == turns[1])
    }

    @Test fun `light is a tip and never blocks the shot`() {
        val backlit = advise(goodFull.copy(light = Light(50f, 150f)), Shot.FULL_BODY)
        assertEquals(LightTip.BACKLIT, backlit.lightTip)
        assertTrue(backlit.ready)
        assertFalse(Check.LIGHT in backlit.passed)
        assertNull(advise(goodFull.copy(light = Light(60f, 90f)), Shot.FULL_BODY).lightTip)
        assertEquals(LightTip.TOO_DARK, advise(goodFull.copy(light = Light(20f, 20f)), Shot.FULL_BODY).lightTip)
        val byALamp = advise(goodFull.copy(light = Light(110f, 30f)), Shot.FULL_BODY)
        assertNull(byALamp.lightTip)
        assertEquals(CameraMode.NIGHT, byALamp.mode)
    }

    @Test fun `waits for open eyes`() {
        assertEquals(Move.WAIT_FOR_EYES, move(goodFull.copy(eyesOpen = 0.1f), Shot.FULL_BODY))
    }

    @Test fun `one odd frame does not change the instruction`() {
        val coach = Coach()
        (0L..1000L step 50).forEach { coach.advise(goodFull.frame(it), Shot.FULL_BODY) }
        assertTrue(coach.advise(goodFull.copy(roll = 20f).frame(1050), Shot.FULL_BODY).ready)
        assertTrue(coach.advise(goodFull.frame(1100), Shot.FULL_BODY).ready)
    }

    @Test fun `person leaving is noticed`() {
        val coach = Coach()
        (0L..1000L step 50).forEach { coach.advise(goodFull.frame(it), Shot.FULL_BODY) }
        val empty = (1050L..2500L step 50).map {
            coach.advise(goodFull.frame(it).copy(body = null, faces = emptyList()), Shot.FULL_BODY)
        }.last()
        assertEquals(Move.STAND_HERE, empty.instruction.move)
        assertNull(empty.subject)
    }

    private fun posing(wanted: Posture, actual: Pose): Advice {
        val coach = Coach()
        val scene = goodFull.copy(pose = actual)
        return (0L..1500L step 50).map { coach.advise(scene.frame(it), Shot.FULL_BODY, Plan(postures = listOf(wanted))) }.last()
    }

    @Test fun `every posture matches itself and its mirror image`() {
        for (posture in Posture.entries.filter { it.suits(Shot.FULL_BODY) }) {
            assertEquals("$posture", Move.SHOOT, posing(posture, posture.pose).instruction.move)
            assertEquals("$posture mirrored", Move.SHOOT, posing(posture, posture.pose.mirrored()).instruction.move)
        }
    }

    @Test fun `asks for the limb that is off`() {
        val arms = posing(Posture.ARMS_CROSSED, Posture.ANKLES_CROSSED.pose)
        assertEquals(Move.BEND_ELBOW, arms.instruction.move)
        assertEquals(Bone.FOREARM, arms.instruction.limb!!.bone)
        assertFalse(Check.POSE in arms.passed)

        val hip = posing(Posture.HAND_ON_HIP, Posture.WEIGHT_ON_ONE_LEG.pose)
        assertEquals(Instruction(Move.RAISE_ARM, limb = Limb(Bone.UPPER_ARM, onLeft = false)), hip.instruction)
        assertEquals(true, hip.pose!!.limbs[Limb(Bone.THIGH, onLeft = true)])
    }

    @Test fun `hidden limbs are not judged`() {
        val pose = Posture.HAND_ON_HIP.pose
        val hidden = pose.copy(right = Side(pose.right.shoulder), left = pose.left.copy(knee = null, ankle = null))
        val advice = posing(Posture.HAND_ON_HIP, hidden)
        assertEquals(Move.SHOOT, advice.instruction.move)
    }

    private fun group(vararg xs: Float, size: Float = 0.08f, y: Float = 0.34f, pitch: Float = 0f): Advice {
        val coach = Coach()
        val faces = xs.map { Face(Box(it - size / 2, y - size / 2, it + size / 2, y + size / 2)) }
        return (0L..7000L step 50).map {
            coach.advise(Frame(it, 0.75f, 0.66f, 0f, pitch, faces = faces, zoom = 1f, maxZoom = 1f))
        }.last()
    }

    @Test fun `several faces are framed as a group`() {
        val good = group(0.25f, 0.5f, 0.75f, pitch = -2f)
        assertEquals(Shot.GROUP, good.shot)
        assertEquals(Move.SHOOT, good.instruction.move)
        assertEquals(Move.STEP_BACK, group(0.04f, 0.5f, 0.96f).instruction.move)
        assertEquals(Move.STEP_CLOSER, group(0.45f, 0.55f, size = 0.045f).instruction.move)
    }
}

class TiltTest {
    @Test fun `upright phone is level in every display rotation`() {
        listOf(Triple(0f, 9.8f, 0), Triple(9.8f, 0f, 1), Triple(0f, -9.8f, 2), Triple(-9.8f, 0f, 3))
            .forEach { (x, y, turns) ->
                val tilt = Tilt.fromGravity(x, y, 0f, turns)!!
                assertEquals(0f, tilt.rollDeg, 0.01f)
                assertEquals(0f, tilt.pitchDeg, 0.01f)
            }
    }

    @Test fun `leaning left reads the same however the phone is held`() {
        // Ten degrees counterclockwise from each way of holding it.
        for (turns in 0..3) {
            val angle = Math.toRadians(turns * 90.0 + 10)
            val tilt = Tilt.fromGravity((9.8 * Math.sin(angle)).toFloat(), (9.8 * Math.cos(angle)).toFloat(), 0f, turns)!!
            assertEquals("held $turns", 10f, tilt.rollDeg, 0.01f)
        }
    }

    @Test fun `screen facing the sky means the camera points down`() {
        assertEquals(-90f, Tilt.fromGravity(0f, 0f, 9.8f, 0)!!.pitchDeg, 0.01f)
    }

    @Test fun `no reading in free fall`() = assertNull(Tilt.fromGravity(0f, 0f, 0f, 0))
}

class BrightnessTest {
    /** Buffer 4 wide, 2 high; its left half is bright. */
    private fun map(rotation: Int): Brightness {
        val w = 96; val h = 48
        val data = ByteArray(w * h) { if (it % w < w / 2) 200.toByte() else 20 }
        return Brightness.fromLuma(java.nio.ByteBuffer.wrap(data), w, h, w, 1, rotation)
    }

    @Test fun `a bright sky over dark houses is not the night`() {
        fun light(bright: Float, high: Int, low: Int): Float {
            val data = ByteArray(96 * 96) { if (it < 96 * 96 * bright) high.toByte() else low.toByte() }
            return Brightness.fromLuma(java.nio.ByteBuffer.wrap(data), 96, 96, 96, 1, 0).light()
        }
        assertTrue("street lamps", light(0.05f, 220, 35) < 50)
        assertTrue("a street canyon", light(0.2f, 190, 12) > 50)
    }

    @Test fun `areas follow the rotation`() {
        assertEquals(200f, map(0).mean(Box(0f, 0f, 0.4f, 1f)), 0.1f)
        // Turned 90 degrees clockwise, the left edge becomes the top.
        assertEquals(200f, map(90).mean(Box(0f, 0f, 1f, 0.4f)), 0.1f)
        assertEquals(20f, map(180).mean(Box(0f, 0f, 0.4f, 1f)), 0.1f)
        assertEquals(20f, map(270).mean(Box(0f, 0f, 1f, 0.4f)), 0.1f)
        assertEquals(110f, map(90).mean(), 0.1f)
    }
}

class ViewfinderTest {
    private val w = 540
    private val h = 1210

    private fun screen(area: Box, dark: Box? = null) = ByteArray(w * h) {
        val x = (it % w + 0.5f) / w
        val y = (it / w + 0.5f) / h
        fun Box.holds() = x in left..right && y in top..bottom
        when {
            dark?.holds() == true -> 0
            area.holds() -> 90
            // A row of buttons on each bar.
            (it / w == 40 || it / w == h - 100) && it % 60 < 20 -> 200.toByte()
            else -> 0
        }
    }

    private fun assertBox(expected: Box, actual: Box?) {
        assertEquals(expected.left, actual!!.left, 0.01f)
        assertEquals(expected.top, actual.top, 0.01f)
        assertEquals(expected.right, actual.right, 0.01f)
        assertEquals(expected.bottom, actual.bottom, 0.01f)
    }

    private val photo = Box(0f, 0.12f, 1f, 0.12f + w * 4f / 3 / h)

    @Test fun `finds the picture between the bars`() = assertBox(photo, Viewfinder().update(screen(photo), w, h))

    @Test fun `finds a picture beside the controls`() {
        val area = Box(0f, 0.2f, 0.7f, 0.2f + 0.7f * w * 4 / 3 / h)
        assertBox(area, Viewfinder().update(screen(area), w, h))
    }

    @Test fun `a dark person does not split the picture`() =
        assertBox(photo, Viewfinder().update(screen(photo, dark = Box(0.35f, 0.3f, 0.7f, 0.7f)), w, h))

    @Test fun `black clothes from side to side do not cut the picture`() =
        assertBox(photo, Viewfinder().update(screen(photo, dark = Box(0.1f, 0.3f, 1f, 0.42f)), w, h))

    @Test fun `keeps the last picture through a passing screen`() {
        val finder = Viewfinder()
        finder.update(screen(photo), w, h)
        assertBox(photo, finder.update(screen(Box(0f, 0f, 1f, 1f)), w, h))
        assertBox(photo, finder.update(screen(Box(0f, 0f, 0f, 0f)), w, h))
        repeat(20) { finder.update(screen(photo), w, h) }
        assertBox(photo, finder.area)
        repeat(45) { finder.update(screen(Box(0f, 0f, 1f, 1f)), w, h) }
        assertBox(Box(0f, 0f, 1f, 1f), finder.area)
    }

    @Test fun `settles on the picture after another app filled the screen`() {
        val finder = Viewfinder()
        repeat(5) { finder.update(screen(Box(0f, 0f, 1f, 1f)), w, h) }
        repeat(40) { finder.update(screen(photo), w, h) }
        assertBox(photo, finder.area)
    }

    @Test fun `a menu over the camera leaves nothing behind`() {
        val finder = Viewfinder()
        val menu = Box(0f, 0f, 1f, 1f)
        repeat(3) { finder.update(screen(photo), w, h) }
        assertTrue(finder.steady)
        finder.update(screen(menu), w, h)
        assertFalse("not a picture to use", finder.steady)
        repeat(60) { finder.update(screen(menu), w, h) }
        repeat(3) { finder.update(screen(photo), w, h) }
        assertBox(photo, finder.area)
        finder.update(screen(photo), w, h)
        assertTrue(finder.steady)
    }

    @Test fun `forgets a picture that is gone`() {
        val finder = Viewfinder()
        finder.update(screen(photo), w, h)
        repeat(60) { finder.update(screen(Box(0f, 0f, 0f, 0f)), w, h) }
        assertNull(finder.area)
    }

    @Test fun `the guide's own card may hide an edge or lie on the picture`() {
        for (card in listOf(0.05f..0.17f, 0.3f..0.4f, 0.4f..0.55f)) {
            val hiding = Box(0f, card.start, 1f, card.endInclusive)
            assertBox(photo, Viewfinder().update(screen(photo, dark = hiding), w, h, card))
        }
    }

    @Test fun `dark things light up as the phone moves`() {
        val finder = Viewfinder()
        val dark = listOf(Box(0f, 0.3f, 0.8f, 0.5f), Box(0.2f, 0.15f, 1f, 0.3f))
        repeat(4) { finder.update(screen(photo, dark = dark[it % 2]), w, h) }
        assertBox(photo, finder.area)
    }
}

class FocalTest {
    @Test fun `cropping the sensor keeps the lens`() {
        val long = focalOverHeight(23f, 3f / 4)
        assertEquals(0.664f, long, 0.01f)
        assertEquals("16:9 upright uses the full long side", long, focalOverHeight(23f, 9f / 16), 0.001f)
        assertEquals("square is the short side", long * 4 / 3, focalOverHeight(23f, 1f), 0.001f)
        assertEquals("4:3 sideways is the short side", long * 4 / 3, focalOverHeight(23f, 4f / 3), 0.001f)
        assertEquals("16:9 sideways", long * 16 / 9, focalOverHeight(23f, 16f / 9), 0.001f)
    }
}

class DirectorTest {
    private fun picture(busyLeft: Boolean): Brightness {
        val data = ByteArray(96 * 96) {
            val x = it % 96
            val busy = (x < 48) == busyLeft
            if (busy && (x / 4 + it / 96 / 4) % 2 == 0) 220.toByte() else 100
        }
        return Brightness.fromLuma(java.nio.ByteBuffer.wrap(data), 96, 96, 96, 1, 0)
    }

    @Test fun `recognises the place and holds on to it`() {
        val director = Director()
        val beach = mapOf("Beach" to 0.8f, "Sky" to 0.9f, "Smile" to 0.9f)
        val plans = List(10) { director.plan(beach, picture(true), false) }
        assertEquals(Scene.SCENERY, plans.last().scene)
        assertEquals("one odd reading", Scene.SCENERY, director.plan(mapOf("Food" to 0.9f), picture(true), false).scene)
        assertEquals(Scene.MEAL, List(15) { director.plan(mapOf("Food" to 0.9f), picture(true), false) }.last().scene)
        assertEquals(Scene.PLAIN, Director().plan(emptyMap(), picture(true), false).scene)
    }

    @Test fun `tells rooms from streets, though both are buildings`() {
        fun scene(vararg labels: Pair<String, Float>) = Director().let { d -> List(10) { d.plan(mapOf(*labels), picture(true), false) } }.last().scene
        assertEquals(Scene.INDOOR, scene("Building" to 0.71f, "Room" to 0.68f, "Metal" to 0.64f))
        assertEquals(Scene.CITY, scene("Building" to 0.78f))
        assertEquals(Scene.CITY, scene("Building" to 0.77f, "Church" to 0.69f))
    }

    @Test fun `knows what fills the picture`() {
        fun plan(vararg labels: Pair<String, Float>) = Director().let { d -> List(10) { d.plan(mapOf(*labels), picture(true), false) } }.last()
        assertEquals(Thing.FOOD, plan("Food" to 0.98f, "Cake" to 0.89f).thing)
        assertEquals(Thing.FLOWER, plan("Petal" to 0.99f, "Flower" to 0.98f, "Food" to 0.83f).thing)
        assertTrue("no pose for a dog", plan("Dog" to 0.99f).natural)
        assertNull(plan("Kitchen" to 0.92f, "Food" to 0.5f).thing)
    }

    @Test fun `stands the person on the calm side`() {
        assertEquals(2f / 3, Director().plan(emptyMap(), picture(busyLeft = true), false).sideX, 0.01f)
        assertEquals(1f / 3, Director().plan(emptyMap(), picture(busyLeft = false), false).sideX, 0.01f)
    }

    @Test fun `someone in the frame does not move the spot`() {
        val director = Director()
        director.plan(emptyMap(), picture(busyLeft = true), false)
        val after = List(20) { director.plan(emptyMap(), picture(busyLeft = false), true) }.last()
        assertEquals(2f / 3, after.sideX, 0.01f)
    }
}

class HeldTest {
    @Test fun `knows which side is up`() {
        assertEquals(0, Tilt.quarterTurns(0f, 9.8f, 0f, 2))
        assertEquals("top to the left", 1, Tilt.quarterTurns(9.8f, 0f, 1f, 0))
        assertEquals("top to the right", 3, Tilt.quarterTurns(-9.8f, 0f, 1f, 0))
        assertEquals(2, Tilt.quarterTurns(0f, -9.8f, 0f, 0))
        assertEquals("flat on a table", 1, Tilt.quarterTurns(0.5f, 1f, 9.7f, 1))
        assertEquals("halfway", 1, Tilt.quarterTurns(6.9f, 6.9f, 0f, 1))
    }
}

class PersonFilterTest {
    private fun body(x: Float) = Body(Pt(x, 0.3f), Pt(x, 0.4f), 0.15f, Pt(x, 0.6f))
    private fun face(x: Float) = Face(Box(x - 0.05f, 0.25f, x + 0.05f, 0.35f))

    @Test fun `a body without a face is not a person`() =
        assertNull(PersonFilter().check(body(0.5f), listOf(face(0.9f)), 0))

    @Test fun `someone seen from behind is a person when all of them shows`() {
        val whole = body(0.5f).copy(whole = true)
        assertEquals(whole, PersonFilter().check(whole, emptyList(), 0))
        val coach = Coach()
        val frame = Frame(0, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, body = whole)
        val advice = listOf(0L, 100L, 1000L).map { coach.advise(frame.copy(timeMs = it)) }.last()
        assertTrue("left as they are", advice.candid && advice.posture == null)
    }

    @Test fun `legs squeezed under a large face are not believed`() {
        // The torso would be shorter than the face is high.
        val large = Face(Box(0.35f, 0.15f, 0.65f, 0.45f))
        assertNull(PersonFilter().check(body(0.5f), listOf(large), 0)!!.hip)
        assertTrue(PersonFilter().check(body(0.5f), listOf(face(0.5f)), 0)!!.hip != null)
        // Hips where they should be, but no room for legs below them.
        val halfBody = Body(Pt(0.5f, 0.3f), Pt(0.5f, 0.45f), 0.3f, Pt(0.5f, 0.85f), Pt(0.5f, 0.97f))
        val seen = PersonFilter().check(halfBody, listOf(Face(Box(0.4f, 0.2f, 0.6f, 0.42f))), 0)!!
        assertTrue(seen.hip != null && seen.ankle == null)
    }

    @Test fun `someone who turns away stays a person`() {
        val filter = PersonFilter()
        assertTrue(filter.check(body(0.5f), listOf(face(0.5f)), 0) != null)
        assertTrue(filter.check(body(0.55f), emptyList(), 100) != null)
        assertNull("somewhere else", filter.check(body(0.9f), emptyList(), 200))
        assertNull("much later", filter.check(body(0.55f), emptyList(), 2000))
    }
}

class FramingTest {
    private fun advice(subject: Box) =
        Advice(Instruction(Move.SHOOT), Shot.HALF_BODY, subject = subject, target = Box(0.2f, 0.1f, 0.8f, 0.9f))

    @Test fun `someone placed well fills the picture`() {
        val framing = advice(Box(0.2f, 0.1f, 0.8f, 0.9f)).framing!!
        assertEquals(0f, framing.left, 0.001f)
        assertEquals(1f, framing.bottom, 0.001f)
    }

    @Test fun `someone small on the right gets a small box there`() {
        val advice = advice(Box(0.6f, 0.4f, 0.9f, 0.8f))
        val framing = advice.framing!!
        assertEquals(0.5f, framing.left, 0.001f)
        assertEquals(1f, framing.right, 0.001f)
        assertEquals(0.35f, framing.top, 0.001f)
    }
}

class SettingsTest {
    private fun settings(shot: Shot, light: Light? = null) =
        Coach().advise(Frame(0, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, light = light, maxZoom = 3f), shot)

    @Test fun `a face needs zoom and a blurred background`() {
        val advice = settings(Shot.CLOSE_UP)
        assertEquals(CameraMode.PORTRAIT, advice.mode)
        assertTrue("zoom ${advice.zoom}", advice.zoom!! >= 2f)
    }

    @Test fun `a person with the view needs neither`() {
        val advice = settings(Shot.SCENIC)
        assertEquals(CameraMode.PHOTO, advice.mode)
        assertEquals(1f, advice.zoom!!, 0f)
    }
}

class PanelTest {
    private fun row(y: Float, chosen: String, vararg names: String) = names.mapIndexed { i, name ->
        Control(name, Box(i * 0.15f, y, i * 0.15f + 0.1f, y + 0.03f), name == chosen)
    }

    /** As on the Honor, where only the x marks the zoom in use. */
    private fun camera(mode: String = "PHOTO", vararg zooms: String = arrayOf("0.5", "1x", "2", "3", "6")) =
        row(0.05f, "", "10", "3") + row(0.67f, "", *zooms) + row(0.77f, mode, "NIGHT", "PORTRAIT", "PHOTO", "VIDEO", "PRO")

    @Test fun `finds the modes and the zoom`() {
        val controls = camera()
        val panel = Panel.read(controls)
        assertEquals(CameraMode.PHOTO, panel.mode)
        assertEquals(1f, panel.zoom!!, 0f)
        assertEquals("2", controls[panel.zooms.getValue(2f)].text)
        assertEquals(0.685f, controls[panel.zooms.getValue(3f)].box.centerY, 0.001f)
        assertEquals("PORTRAIT", controls[panel.modes.getValue(CameraMode.PORTRAIT)].text)
    }

    @Test fun `a lone number is not a zoom`() = assertTrue(Panel.read(row(0.05f, "", "10", "3")).zooms.isEmpty())

    @Test fun `sets the mode, then the zoom, then stops`() {
        val operator = Operator()
        fun tap(controls: List<Control>, time: Long) =
            operator.next(Panel.read(controls), CameraMode.PORTRAIT, 2f, time)?.let { controls[it].text }
        assertNull("not at once", tap(camera(), 0))
        assertEquals("PORTRAIT", tap(camera(), 2000))
        assertNull("gives it time", tap(camera("PORTRAIT"), 2700))
        assertEquals("2", tap(camera("PORTRAIT"), 4000))
        val done = camera("PORTRAIT", "0.5", "1", "2x", "3", "6")
        assertNull(tap(done, 6000))
        assertNull("a change by hand stays", tap(camera("PHOTO"), 9000))
        assertTrue(!operator.stuck)
    }

    @Test fun `leaves video alone`() {
        val operator = Operator()
        val panel = Panel.read(camera("VIDEO"))
        repeat(9) { assertNull(operator.next(panel, CameraMode.PHOTO, 1f, it * 1000L)) }
    }

    @Test fun `says when the camera shows nothing it knows`() {
        val operator = Operator()
        repeat(3) { assertNull(operator.next(Panel.read(emptyList()), CameraMode.PHOTO, 2f, it * 1000L)) }
        assertTrue(operator.stuck)
    }
}

class PlaceTest {
    private val scenery = Plan(Scene.SCENERY)

    private fun advise(pitch: Float, roll: Float = 0f, sightX: Float? = null, plan: Plan = scenery, shot: Shot = Shot.AUTO): Advice {
        val coach = Coach()
        val frame = Frame(0, 0.75f, focalOverHeight(23f, 0.75f), roll, pitch, sightX = sightX)
        coach.advise(frame, shot, plan)
        coach.advise(frame.copy(timeMs = 100), shot, plan)
        return coach.advise(frame.copy(timeMs = 1000), shot, plan)
    }

    @Test fun `puts the horizon on a third`() {
        // The horizon is a little above the middle.
        val advice = advise(pitch = -4f)
        assertEquals(Shot.VIEW, advice.shot)
        assertEquals(Move.AIM_DOWN, advice.instruction.move)
        assertTrue("the box reaches down", advice.framing!!.top > 0.06f)
        assertEquals(Move.SHOOT, advise(pitch = -14f).instruction.move)
    }

    @Test fun `levels the horizon first`() =
        assertEquals(Move.ROTATE_CLOCKWISE, advise(pitch = -4f, roll = 3f).instruction.move)

    @Test fun `ignores a horizon far out of sight`() =
        assertEquals(Move.SHOOT, advise(pitch = 50f).instruction.move)

    @Test fun `a room is taken upright`() {
        val room = Plan(Scene.INDOOR)
        val straight = advise(pitch = 0f, plan = room)
        assertEquals(Move.SHOOT, straight.instruction.move)
        assertNull(straight.skyFirst)
        assertEquals(Move.AIM_UP, advise(pitch = -14f, plan = room).instruction.move)
    }

    @Test fun `food fills the picture whatever the horizon does`() {
        val meal = Plan(Scene.MEAL, thing = Thing.FOOD)
        fun at(zoom: Float): Advice {
            val coach = Coach()
            val frame = Frame(0, 0.75f, focalOverHeight(23f, 0.75f) * zoom, 0f, -5f, zoom = zoom, maxZoom = 3f)
            return listOf(0L, 100L, 1000L).map { coach.advise(frame.copy(timeMs = it), Shot.AUTO, meal) }.last()
        }
        assertEquals(Instruction(Move.ZOOM_IN, 2f), at(1f).instruction)
        assertEquals(Box(0.25f, 0.25f, 0.75f, 0.75f), at(1f).view)
        assertEquals(Move.SHOOT, at(2f).instruction.move)
        assertEquals(Thing.FOOD, at(2f).thing)
    }

    @Test fun `asks for night mode in the dark, but not at sunset`() {
        fun mode(brightness: Float, sunset: Sunset? = null): CameraMode {
            val coach = Coach()
            val frame = Frame(0, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, sunset = sunset, brightness = brightness)
            return listOf(0L, 1000L).map { coach.advise(frame.copy(timeMs = it), Shot.AUTO, scenery) }.last().mode
        }
        assertEquals(CameraMode.NIGHT, mode(30f))
        assertEquals(CameraMode.PHOTO, mode(70f))
        assertEquals(CameraMode.PHOTO, mode(30f, Sunset(0.6f, 0.5f)))
    }

    private fun atSunset(horizon: Float, sun: Float?, zoom: Float = 2f, known: Boolean = true, plan: Plan = scenery): Advice {
        val coach = Coach()
        val frame = Frame(
            0, 0.75f, focalOverHeight(23f, 0.75f) * zoom, 0f, 0f,
            zoom = zoom, maxZoom = 3f, sunset = Sunset(horizon, sun), zoomKnown = known,
        )
        return listOf(0L, 100L, 1000L).map { coach.advise(frame.copy(timeMs = it), Shot.AUTO, plan) }.last()
    }

    @Test fun `a sunset gets more sky than sand`() {
        assertEquals(Move.AIM_UP, atSunset(0.49f, 0.35f).instruction.move)
        assertEquals("not the sand", Move.AIM_UP, atSunset(0.36f, 0.35f).instruction.move)
        val ready = atSunset(0.67f, 0.64f)
        assertEquals(Move.SHOOT, ready.instruction.move)
        assertTrue(ready.sunset && ready.skyFirst == true)
        assertEquals("a plan from outside may differ", Move.AIM_DOWN, atSunset(0.5f, null, plan = scenery.copy(skyFirst = false)).instruction.move)
    }

    @Test fun `the sun goes to the nearest third`() {
        assertEquals(Move.AIM_RIGHT, atSunset(0.67f, 0.95f).instruction.move)
        assertEquals(Move.AIM_LEFT, atSunset(0.67f, 0.05f).instruction.move)
        assertEquals(Move.AIM_LEFT, atSunset(0.67f, 0.55f).instruction.move)
    }

    @Test fun `comes closer to the sun, but only when it knows the zoom`() {
        val far = atSunset(0.6f, 0.6f, zoom = 1f)
        assertEquals(Instruction(Move.ZOOM_IN, 2f), far.instruction)
        assertEquals(0.5f, far.view!!.width, 0.01f)
        assertEquals("the horizon is on its lower third", 0.6f, far.view!!.top + far.view!!.height * 2 / 3, 0.01f)
        assertEquals("first back into the picture", Move.AIM_RIGHT, atSunset(0.6f, 0.95f, zoom = 1f).instruction.move)
        val unknown = atSunset(0.67f, 0.64f, zoom = 1f, known = false)
        assertEquals(Move.SHOOT, unknown.instruction.move)
        assertEquals("still suggested", 2f, unknown.zoom)
    }

    @Test fun `turns towards the main sight`() {
        val plan = Plan(Scene.SCENERY, Shot.VIEW, sideX = 1f / 3)
        assertEquals(Move.AIM_RIGHT, advise(-14f, sightX = 0.6f, plan = plan).instruction.move)
        assertEquals(Move.SHOOT, advise(-14f, sightX = 0.35f, plan = plan).instruction.move)
    }

    @Test fun `without people it frames the place, whatever the place is`() {
        for (scene in Scene.entries) {
            val advice = advise(if (scene == Scene.INDOOR) 0f else -14f, plan = Plan(scene))
            assertEquals("$scene", Shot.VIEW, advice.shot)
            assertEquals(Move.SHOOT, advice.instruction.move)
            assertNull(advice.target)
            assertNull("nobody is made up", advice.withPerson)
        }
        val asked = advise(-14f, plan = Plan(Scene.CITY, Shot.FULL_BODY)).withPerson!!
        assertTrue("ready for the one the plan asks for", asked.shot == Shot.FULL_BODY && asked.target != null)
        assertNull(advise(-14f, plan = Plan(Scene.CITY, Shot.VIEW)).withPerson)
        assertNull(advise(-14f, plan = Plan(Scene.CITY), shot = Shot.VIEW).withPerson)
    }

    @Test fun `a crowd far away belongs to the place`() {
        fun crowd(size: Float) = Frame(
            0, 1.33f, focalOverHeight(23f, 1.33f), 0f, -14f,
            faces = (0..3).map { Face(Box(0.2f + it * 0.1f, 0.6f, 0.2f + it * 0.1f + size, 0.6f + size)) },
        )
        assertEquals(Shot.VIEW, Coach().advise(crowd(0.03f)).shot)
        assertEquals(Shot.GROUP, Coach().advise(crowd(0.06f)).shot)
        assertEquals("when asked for", Shot.GROUP, Coach().advise(crowd(0.03f), Shot.GROUP).shot)
    }

    @Test fun `a person who walks in is coached`() {
        val person = Body(Pt(0.5f, 0.3f), Pt(0.5f, 0.36f), 0.1f, Pt(0.5f, 0.5f), Pt(0.5f, 0.8f))
        val frame = Frame(0, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, body = person)
        val advice = Coach().advise(frame, plan = Plan(Scene.SCENERY, Shot.VIEW))
        assertTrue("${advice.shot}", advice.shot != Shot.VIEW && advice.subject != null)
    }
}

class SittingTest {
    /** At a table, seen from the side. The hips are the detector's guess, far too high, and nothing below them shows. */
    private val left = Side(Pt(0.33f, 0.6f), Pt(0.31f, 0.73f), Pt(0.39f, 0.78f), Pt(0.37f, 0.72f))
    private val right = Side(Pt(0.48f, 0.57f), Pt(0.57f, 0.6f), null, Pt(0.45f, 0.68f))
    private val atTable = Body(Pt(0.48f, 0.525f), Pt(0.405f, 0.585f), 0.12f, Pt(0.41f, 0.7f), null, left, right)
    private val head = Box(0.36f, 0.43f, 0.53f, 0.57f)

    private val smallHead = Box(0.36f, 0.5f, 0.45f, 0.555f)

    private fun advise(body: Body, yaw: Float, plan: Plan = Plan(Scene.INDOOR), poseTurn: Int = 0, eyes: Float? = null): Advice {
        val coach = Coach()
        return (0L..2000L step 100).map {
            val face = Face(if (body.shoulderWidth < 0.1f) smallHead else head, yaw, eyes)
            coach.advise(
                Frame(it, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, body, listOf(face), zoom = 1f, maxZoom = 3f),
                plan = plan, poseTurn = poseTurn,
            )
        }.last()
    }

    @Test fun `someone busy at a table is left as they are`() {
        val advice = advise(atTable, yaw = 45f, eyes = 0.1f)
        assertEquals(Shot.UPPER_BODY, advice.shot)
        assertTrue(advice.candid)
        assertNull(advice.posture)
        assertEquals("space where they look", 1f / 3, advice.target!!.centerX, 0.01f)
        assertEquals(2f / 3, advise(atTable, yaw = -45f).target!!.centerX, 0.01f)
        assertTrue("${advice.instruction}", advice.instruction.move !in listOf(Move.ZOOM_IN, Move.STEP_BACK, Move.STEP_CLOSER, Move.WAIT_FOR_EYES))
        assertEquals(CameraMode.PORTRAIT, advice.mode)
    }

    @Test fun `looking at the camera they get poses for the upper body when asked`() {
        val advice = advise(atTable, yaw = 0f)
        assertFalse(advice.candid)
        assertNull(advice.posture)
        for (turn in 1..3) assertTrue(advise(atTable, 0f, poseTurn = turn).posture!!.suits(Shot.UPPER_BODY))
    }

    /** Knees to the right of the hips and [drop] below them, and the feet below the knees, in torso lengths. */
    private fun withLegs(drop: Float, forward: Float, feet: Float?): Body {
        val out = forward * 0.115f / 0.75f
        fun below(x: Float, torsos: Float) = Pt(x, 0.7f + torsos * 0.115f)
        fun legs(side: Side, x: Float) =
            side.copy(hip = below(x, 0f), knee = below(x + out, drop), ankle = feet?.let { below(x + out, it) })
        return atTable.copy(
            eye = Pt(0.405f, 0.525f), shoulderWidth = 0.08f, hip = below(0.405f, 0f), ankle = feet?.let { below(0.45f + out, it) },
            left = legs(left, 0.37f), right = legs(right, 0.44f),
            knees = below(0.405f + out, drop), feet = feet?.let { below(0.405f + out, it) },
        )
    }

    private val seated = withLegs(drop = 0.2f, forward = 0.8f, feet = 1f)

    @Test fun `someone who sits is shown down to the feet with a pose for sitting`() {
        val advice = advise(seated, 0f)
        assertEquals(Stance.SITTING, advice.stance)
        assertEquals(Shot.SEATED, advice.shot)
        assertTrue(Stance.SITTING in advice.posture!!.stances)
        assertFalse("no drawn figure over them", advice.overlaid)
        for (turn in 1..6) advise(seated, 0f, poseTurn = turn).posture?.let { assertTrue("$it", Stance.SITTING in it.stances) }
    }

    @Test fun `without the feet they are cut above the legs`() {
        val advice = advise(withLegs(0.2f, 0.8f, null), 0f)
        assertEquals(Stance.SITTING, advice.stance)
        assertEquals(Shot.UPPER_BODY, advice.shot)
        assertTrue(Stance.SITTING in advice.posture!!.stances)
    }

    @Test fun `whatever ChatGPT asks for never cuts through the legs of someone who sits`() {
        assertEquals(Shot.SEATED, advise(seated, 0f, Plan(Scene.INDOOR, Shot.FULL_BODY)).shot)
        assertEquals(Shot.UPPER_BODY, advise(seated, 0f, Plan(Scene.INDOOR, Shot.HALF_BODY)).shot)
        val standing = withLegs(drop = 0.8f, forward = 0f, feet = 1.6f)
        assertEquals(Stance.STANDING, advise(standing, 0f).stance)
        assertEquals(Shot.FULL_BODY, advise(standing, 0f, Plan(Scene.INDOOR, Shot.SEATED)).shot)
    }

    @Test fun `someone who sits and looks at a phone is asked to sit up`() {
        val advice = advise(seated, 45f, eyes = 0.1f)
        assertTrue(advice.candid && advice.slumped)
        assertNull(advice.posture)
    }

    @Test fun `feet close to the hips mean crouching`() {
        val advice = advise(withLegs(drop = 0.1f, forward = 0.7f, feet = 0.5f), 0f)
        assertEquals(Stance.LOW, advice.stance)
        assertTrue(Stance.LOW in advice.posture!!.stances)
    }

    @Test fun `folded legs are on the ground even with hidden feet`() {
        val body = withLegs(drop = 0.05f, forward = 0f, feet = null)
        val wide = body.copy(left = body.left!!.copy(knee = Pt(0.28f, 0.706f)), right = body.right!!.copy(knee = Pt(0.53f, 0.706f)))
        assertEquals(Stance.LOW, advise(wide, 0f).stance)
    }

    @Test fun `a child far below an adult is a reason to go down`() {
        fun together(second: Float) = Coach().let { coach ->
            (0L..2000L step 100).map {
                val faces = listOf(Face(Box(0.4f, 0.3f, 0.49f, 0.37f)), Face(Box(0.52f, second, 0.61f, second + 0.07f)))
                coach.advise(Frame(it, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, null, faces, zoom = 1f, maxZoom = 3f))
            }.last()
        }
        assertTrue(together(0.5f).headsApart)
        assertFalse(together(0.33f).headsApart)
    }

    @Test fun `a picture is outdated after a while in another place`() {
        val here = List(64) { 100f }
        val there = List(64) { 180f }
        val kept = KeptPicture(here, 0)
        assertFalse(kept.outdated(there, 30_000))
        assertFalse("shown for a while first", kept.outdated(there, 40_000))
        assertFalse(kept.outdated(here, 41_000))
        assertFalse(kept.outdated(there, 50_000))
        assertTrue(kept.outdated(there, 57_000))
        assertTrue("too old", KeptPicture(here, 0).outdated(here, 400_000))
    }

    @Test fun `ChatGPT can leave someone as they are`() =
        assertNull(advise(atTable, 0f, Plan(Scene.INDOOR, Shot.HALF_BODY, natural = true)).posture)

    @Test fun `one glance aside changes nothing`() {
        val coach = Coach()
        fun at(time: Long, yaw: Float) = coach.advise(
            Frame(time, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, atTable, listOf(Face(head, yaw)), maxZoom = 3f),
        )
        (0L..1000L step 100).forEach { at(it, 0f) }
        assertFalse(at(1100, 60f).candid)
        assertFalse(at(1200, 0f).candid)
    }
}

class ScoreTest {
    /** The score after holding still for a moment, at every step of a move. */
    private fun scores(vararg frames: Frame): List<Int> {
        val coach = Coach()
        var time = 0L
        return frames.map { frame ->
            // Long enough for a group to be asked to come together.
            (0..130).map { time += 50; coach.advise(frame.copy(timeMs = time)) }.last().score!!
        }
    }

    private fun place(roll: Float, pitch: Float) = Frame(0, 0.75f, focalOverHeight(23f, 0.75f), roll, pitch)

    private fun faces(size: Float, x: Float = 0.5f, light: Light? = null) = Frame(
        0, 0.75f, 0.66f, 0f, -2f, zoom = 1f, maxZoom = 1f, light = light,
        faces = listOf(-0.25f, 0f, 0.25f).map { dx ->
            val left = x + dx * size / 0.08f - size / 2
            Face(Box(left, 0.34f - size / 2, left + size, 0.34f + size / 2))
        },
    )

    @Test fun `every step towards the best picture raises it`() {
        val place = scores(place(12f, 25f), place(5f, 25f), place(0f, -11f))
        assertEquals("$place", place.sorted().distinct(), place)
        val group = scores(faces(0.045f, 0.75f), faces(0.045f), faces(0.08f))
        assertEquals("$group", group.sorted().distinct(), group)
        assertEquals(10, group.last())
    }

    @Test fun `ten only when there is nothing to correct`() {
        val coach = Coach()
        val advice = (0L..2000L step 50).map { coach.advise(place(0f, -11f).copy(timeMs = it)) }.last()
        assertTrue("${advice.instruction}", advice.ready)
        assertEquals(10, advice.score)
        assertTrue(scores(place(4f, -11f)).last() < 10)
    }

    @Test fun `it holds still in a trembling hand`() {
        val coach = Coach()
        val seen = (0..100).map { coach.advise(place(5f + (it % 3) * 0.4f, 0f).copy(timeMs = it * 50L)).score }
        assertEquals(1, seen.drop(20).distinct().size)
    }

    @Test fun `no score for a person who is not there yet`() =
        assertNull(Coach().advise(place(0f, 0f), Shot.HALF_BODY).score)
}

class SampleTimingTest {
    private val timing = SampleTiming()
    private fun advice(shot: Shot = Shot.HALF_BODY, move: Move = Move.STEP_BACK) = Advice(Instruction(move), shot)
    private fun look(brightness: Float) = List(64) { brightness + it % 5 }

    /** How many are drawn while this lasts. */
    private fun during(times: LongRange, advice: Advice, brightness: (Long) -> Float) =
        times.step(500).count { timing.due(advice, look(brightness(it)), it) }

    @Test fun `drawn once while nothing changes`() =
        assertEquals(1, during(0L..60_000, advice()) { 100f + it % 3 })

    @Test fun `drawn again for another plan or another view`() {
        assertEquals(1, during(0L..10_000, advice()) { 100f })
        assertEquals(1, during(10_500L..20_000, advice(Shot.CLOSE_UP)) { 100f })
        assertEquals(1, during(20_500L..30_000, advice(Shot.CLOSE_UP)) { 160f })
    }

    @Test fun `waits while the phone is moving`() =
        assertEquals(0, during(0L..10_000, advice()) { it / 25f })

    @Test fun `leaves the guide alone at the best moment`() {
        assertEquals(1, during(0L..10_000, advice()) { 100f })
        assertEquals(0, during(10_500L..20_000, advice(move = Move.SHOOT)) { 160f })
    }

    @Test fun `drawn at once when asked`() {
        during(0L..10_000, advice()) { 100f }
        timing.forget()
        assertEquals(1, during(10_500L..12_000, advice()) { 100f })
    }
}

class SunsetTest {
    private fun rgb(r: Int, g: Int, b: Int) = r shl 16 or (g shl 8) or b

    private fun find(sky: Int, land: Int, sunX: Float = 0.7f) = Sunset.find { x, y ->
        val fromSun = kotlin.math.hypot(x - sunX, y - 0.55f)
        if (y > 0.6f) land else if (fromSun < 0.06f) rgb(255, 240, 150) else sky
    }

    @Test fun `finds a low sun over dark land`() {
        val sunset = find(sky = rgb(230, 150, 90), land = rgb(50, 45, 40))!!
        assertEquals(0.6f, sunset.horizonY, 0.02f)
        assertEquals(0.7f, sunset.sunX!!, 0.04f)
    }

    @Test fun `a day at the beach or a dark room is none`() {
        assertNull(find(sky = rgb(110, 160, 220), land = rgb(60, 60, 50)))
        assertNull(find(sky = rgb(230, 150, 90), land = rgb(200, 170, 130)))
        assertNull(Sunset.find { _, _ -> rgb(90, 60, 30) })
    }

    @Test fun `late, only the sky around the sun is bright`() {
        val sunset = Sunset.find { x, y -> if (y < 0.5f && x > 0.35f) rgb(200, 130, 60) else rgb(20, 15, 15) }!!
        assertEquals(0.5f, sunset.horizonY, 0.02f)
    }

    @Test fun `a warm wall over the edge of a table is none`() {
        assertNull(Sunset.find { _, y -> if (y < 0.92f) rgb(230, 170, 90) else rgb(60, 40, 20) })
    }

    @Test fun `a weak edge that covers only a part is none`() {
        assertNull(Sunset.find { x, y -> if (y < 0.4f || x < 0.2f) rgb(230, 170, 90) else rgb(150, 100, 60) })
    }

    @Test fun `one odd reading changes nothing`() {
        val finder = SunsetFinder()
        val sunset = Sunset(0.6f, 0.5f)
        assertNull(finder.follow(sunset, 0))
        finder.follow(sunset, 100)
        assertEquals(sunset, finder.follow(sunset, 200))
        assertEquals(sunset, finder.follow(null, 300))
        assertNull(finder.follow(null, 1500))
    }
}
