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
private data class Scene(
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
        val face = Box(project(-0.08f, 1.5f).x, project(0f, 1.66f).y, project(0.08f, 1.5f).x, project(0f, 1.46f).y)
        return Frame(
            timeMs = time, aspect = aspect, focal = focal, rollDeg = roll, pitchDeg = pitch,
            body = Body(
                eye, shoulder, 0.35f * focal / distance,
                visible(project(0f, 0.9f)), visible(project(0f, 0.07f)),
            ),
            faces = listOf(Face(face, yaw, eyesOpen)),
            light = light, zoom = zoom, maxZoom = maxZoom,
        )
    }
}

class CoachTest {
    private fun advise(scene: Scene, shot: Shot, placement: Placement = Placement.CENTER): Advice {
        val coach = Coach()
        return (0L..1000L step 50).map { coach.advise(scene.frame(it), shot, placement) }.last()
    }

    private fun move(scene: Scene, shot: Shot) = advise(scene, shot).instruction.move

    private val goodFull = Scene(distance = 2.8f, lensHeight = 1.0f, pitch = -3f)
    private val goodHalf = Scene(distance = 1.55f, lensHeight = 1.24f)
    private val goodClose = Scene(distance = 1.38f, lensHeight = 1.59f, pitch = -7f, zoom = 3f)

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

    @Test fun `thirds leaves room where the person looks`() {
        val right = advise(goodFull.copy(yaw = 30f), Shot.FULL_BODY, Placement.THIRDS)
        assertEquals(1f / 3, right.target!!.centerX, 0.01f)
        val left = advise(goodFull.copy(yaw = -30f), Shot.FULL_BODY, Placement.THIRDS)
        assertEquals(2f / 3, left.target!!.centerX, 0.01f)
    }

    @Test fun `light is a tip and never blocks the shot`() {
        val backlit = advise(goodFull.copy(light = Light(50f, 150f)), Shot.FULL_BODY)
        assertEquals(LightTip.BACKLIT, backlit.lightTip)
        assertTrue(backlit.ready)
        assertFalse(Check.LIGHT in backlit.passed)
        assertNull(advise(goodFull.copy(light = Light(60f, 90f)), Shot.FULL_BODY).lightTip)
        assertEquals(LightTip.TOO_DARK, advise(goodFull.copy(light = Light(20f, 20f)), Shot.FULL_BODY).lightTip)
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
        assertEquals(Move.FIND_PERSON, empty.instruction.move)
        assertNull(empty.subject)
    }

    private fun group(vararg xs: Float, size: Float = 0.08f, y: Float = 0.34f, pitch: Float = 0f): Advice {
        val coach = Coach()
        val faces = xs.map { Face(Box(it - size / 2, y - size / 2, it + size / 2, y + size / 2)) }
        return (0L..1000L step 50).map {
            coach.advise(Frame(it, 0.75f, 0.66f, 0f, pitch, faces = faces, zoom = 1f, maxZoom = 1f))
        }.last()
    }

    @Test fun `several faces are framed as a group`() {
        val good = group(0.25f, 0.5f, 0.75f, pitch = -2f)
        assertEquals(Shot.GROUP, good.shot)
        assertEquals(Move.SHOOT, good.instruction.move)
        assertEquals(Move.STEP_BACK, group(0.04f, 0.5f, 0.96f).instruction.move)
        assertEquals(Move.STEP_CLOSER, group(0.45f, 0.55f, size = 0.03f).instruction.move)
    }
}

class TiltTest {
    @Test fun `upright phone is level in every display rotation`() {
        listOf(Triple(0f, 9.8f, 0), Triple(-9.8f, 0f, 1), Triple(0f, -9.8f, 2), Triple(9.8f, 0f, 3))
            .forEach { (x, y, turns) ->
                val tilt = Tilt.fromGravity(x, y, 0f, turns)!!
                assertEquals(0f, tilt.rollDeg, 0.01f)
                assertEquals(0f, tilt.pitchDeg, 0.01f)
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

    @Test fun `keeps the last picture through a passing screen`() {
        val finder = Viewfinder()
        finder.update(screen(photo), w, h)
        assertBox(photo, finder.update(screen(Box(0f, 0f, 1f, 1f)), w, h))
        assertBox(photo, finder.update(screen(Box(0f, 0f, 0f, 0f)), w, h))
        repeat(4) { finder.update(screen(Box(0f, 0f, 1f, 1f)), w, h) }
        assertBox(Box(0f, 0f, 1f, 1f), finder.area)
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
