package io.github.jazztong.cocam.coach

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * Turns what the camera sees into one instruction at a time for the photographer.
 *
 * Distances come from the apparent torso size and an average adult torso length. Camera height comes
 * from the horizon: whatever part of the person the horizon line crosses is level with the lens.
 *
 * Holds state between frames to keep the advice steady, so feed it from a single thread.
 */
class Coach {
    private var body: Body? = null
    private var lastSeenMs = 0L
    private var autoShot = Shot.HALF_BODY
    private var thirdX = 1f / 3
    private val passed = mutableSetOf<Check>()

    private var shown = Instruction(Move.FIND_PERSON)
    private var pending: Move? = null
    private var pendingSinceMs = 0L

    fun advise(frame: Frame, shot: Shot = Shot.AUTO, placement: Placement = Placement.CENTER): Advice {
        val group = groupIn(frame.faces, shot)
        val person = if (group == null && shot != Shot.GROUP) smooth(frame) else null
        val subject = when {
            group != null -> groupSubject(group, frame)
            person != null -> {
                val resolved = if (shot == Shot.AUTO) pickShot(person) else shot
                personSubject(person, resolved, targetX(person, frame, placement), frame)
            }
            else -> null
        }
        if (subject == null) {
            passed.clear()
            return Advice(steady(Instruction(Move.FIND_PERSON), frame.timeMs), shot)
        }

        val next = evaluate(subject, frame)
        val tip = lightTip(frame.light)
        if (tip == null) passed += Check.LIGHT else passed -= Check.LIGHT
        return Advice(
            instruction = steady(next, frame.timeMs),
            shot = subject.shot,
            passed = passed.toSet(),
            lightTip = tip,
            subject = subject.box,
            target = subject.target,
        )
    }

    private class Subject(
        val shot: Shot,
        val box: Box,
        val target: Box,
        /** Apparent size over wanted size: above 1 means too close. */
        val sizeRatio: Float,
        val sizeTolerance: Float,
        val distanceM: Float,
        val minDistanceM: Float,
        /** How far the lens should rise to reach the ideal height; negative means lower it. */
        val raiseM: Float,
        val raiseToleranceM: Float,
        val dx: Float,
        val dy: Float,
    )

    private fun evaluate(s: Subject, frame: Frame): Instruction {
        val wantedDistance = s.distanceM * s.sizeRatio
        val betterZoom = betterZoom(wantedDistance, s.minDistanceM, frame)
        val sizeError = max(s.sizeRatio, 1 / s.sizeRatio)
        val distanceOk = check(Check.DISTANCE, sizeError - 1, s.sizeTolerance) && betterZoom == null
        if (!distanceOk) passed -= Check.DISTANCE
        val heightOk = check(Check.HEIGHT, abs(s.raiseM), s.raiseToleranceM)
        val levelOk = check(Check.LEVEL, abs(frame.rollDeg), 2.5f)
        val aimOk = check(Check.AIM, max(abs(s.dx), abs(s.dy)), 0.06f)

        val sideways = Instruction(if (s.dx > 0) Move.AIM_RIGHT else Move.AIM_LEFT)
        return when {
            // Someone about to leave the frame cannot be measured well, so bring them back first.
            abs(s.dx) > 0.3f -> sideways
            betterZoom != null -> Instruction(Move.ZOOM_IN, betterZoom)
            !distanceOk -> {
                val steps = max(1, (abs(wantedDistance - s.distanceM) / STEP_M).roundToInt())
                Instruction(if (s.sizeRatio > 1) Move.STEP_BACK else Move.STEP_CLOSER, steps.toFloat())
            }
            !heightOk -> {
                val cm = max(10, (abs(s.raiseM) * 10).roundToInt() * 10)
                Instruction(if (s.raiseM > 0) Move.RAISE_PHONE else Move.LOWER_PHONE, cm.toFloat())
            }
            !levelOk -> Instruction(
                if (frame.rollDeg > 0) Move.ROTATE_CLOCKWISE else Move.ROTATE_COUNTERCLOCKWISE,
            )
            !aimOk && abs(s.dx) >= abs(s.dy) -> sideways
            !aimOk -> Instruction(if (s.dy > 0) Move.AIM_DOWN else Move.AIM_UP)
            frame.faces.any { (it.eyesOpen ?: 1f) < 0.3f } -> Instruction(Move.WAIT_FOR_EYES)
            else -> Instruction(Move.SHOOT)
        }
    }

    /** A check that has passed gets some slack before it fails again, so ticks do not flicker. */
    private fun check(check: Check, error: Float, tolerance: Float): Boolean {
        val ok = error <= if (check in passed) tolerance * 1.4f else tolerance
        if (ok) passed += check else passed -= check
        return ok
    }

    /** Filling the frame from very close stretches faces; zooming in lets the photographer stand back. */
    private fun betterZoom(wantedDistance: Float, minDistance: Float, frame: Frame): Float? {
        if (wantedDistance >= minDistance * 0.9f) return null
        val needed = frame.zoom * minDistance / wantedDistance
        val options = ZOOM_STEPS.filter { it <= frame.maxZoom }
        val pick = options.firstOrNull { it >= needed * 0.9f } ?: options.lastOrNull() ?: return null
        return pick.takeIf { it > frame.zoom * 1.1f }
    }

    // --- One person ---

    private fun smooth(frame: Frame): Body? {
        val seen = frame.body ?: frame.faces.maxByOrNull { it.box.height }?.let(::bodyFromFace)
        val old = body
        if (seen == null) {
            if (frame.timeMs - lastSeenMs > LOST_MS) body = null
            return body
        }
        val stale = old == null || frame.timeMs - lastSeenMs > LOST_MS || abs(old.eye.x - seen.eye.x) > 0.25f
        lastSeenMs = frame.timeMs
        return (if (stale) seen else blend(old, seen)).also { body = it }
    }

    private fun blend(a: Body, b: Body) = Body(
        eye = blend(a.eye, b.eye),
        shoulder = blend(a.shoulder, b.shoulder),
        shoulderWidth = blend(a.shoulderWidth, b.shoulderWidth),
        hip = b.hip?.let { blend(a.hip ?: it, it) },
        ankle = b.ankle?.let { blend(a.ankle ?: it, it) },
    )

    private fun blend(a: Pt, b: Pt) = Pt(blend(a.x, b.x), blend(a.y, b.y))
    private fun blend(a: Float, b: Float) = a + (b - a) * 0.4f

    /** Close up, the face can be found when the shoulders cannot. */
    private fun bodyFromFace(face: Face): Body {
        val torso = face.box.height * TORSO_M / FACE_M
        val eye = Pt(face.box.centerX, face.box.top + face.box.height * 0.35f)
        return Body(eye, Pt(eye.x, eye.y + torso * EYE_TO_SHOULDER), torso * SHOULDER_WIDTH)
    }

    private fun torsoOf(b: Body): Float {
        val fromHead = (b.shoulder.y - b.eye.y) / EYE_TO_SHOULDER
        val fromWidth = b.shoulderWidth / SHOULDER_WIDTH
        // Sitting or bending shortens the torso on screen; the shoulders put a floor under it.
        val measured = b.hip?.let { max(it.y - b.shoulder.y, fromWidth * 0.8f) }
        return max(measured ?: max(fromHead, fromWidth), 0.02f)
    }

    private fun pickShot(b: Body): Shot {
        val torso = torsoOf(b)
        fun fit(s: Shot) = SPECS.getValue(s).let { max(torso / it.torso, it.torso / torso) }
        val best = SPECS.keys.minBy(::fit)
        if (fit(best) * 1.15f < fit(autoShot)) autoShot = best
        return autoShot
    }

    private fun targetX(b: Body, frame: Frame, placement: Placement): Float {
        if (placement == Placement.CENTER) return 0.5f
        val yaw = frame.faces.maxByOrNull { it.box.height }?.yawDeg ?: 0f
        thirdX = when {
            // Leave empty space on the side the person is looking at.
            yaw > 15 -> 1f / 3
            yaw < -15 -> 2f / 3
            b.shoulder.x < 0.45f -> 1f / 3
            b.shoulder.x > 0.55f -> 2f / 3
            else -> thirdX
        }
        return thirdX
    }

    private fun personSubject(b: Body, shot: Shot, targetX: Float, frame: Frame): Subject {
        val spec = SPECS.getValue(shot)
        val torso = torsoOf(b)
        val top = b.eye.y - torso * EYE_TO_CROWN
        val bottom = if (shot == Shot.FULL_BODY && b.ankle != null) {
            b.ankle.y + torso * ANKLE_TO_GROUND
        } else {
            top + torso * spec.span
        }
        val span = max(bottom - top, 0.02f)
        val ratio = span / (spec.bottom - TOP)
        val halfWidth = torso * 0.55f / frame.aspect
        val x = (b.eye.x + b.shoulder.x) / 2
        val lensLevelY = b.shoulder.y + torso * spec.lensBelowShoulder
        return Subject(
            shot = shot,
            box = Box(x - halfWidth, top, x + halfWidth, bottom),
            target = Box(targetX - halfWidth / ratio, TOP, targetX + halfWidth / ratio, spec.bottom),
            sizeRatio = ratio,
            sizeTolerance = 0.15f,
            distanceM = TORSO_M * frame.focal / torso,
            minDistanceM = spec.minDistanceM,
            raiseM = (horizonY(frame) - lensLevelY) / torso * TORSO_M,
            raiseToleranceM = spec.heightToleranceM,
            dx = x - targetX,
            dy = if (shot == Shot.FULL_BODY) (top + bottom - TOP - spec.bottom) / 2 else top - TOP,
        )
    }

    // --- Group ---

    private fun groupIn(faces: List<Face>, shot: Shot): List<Face>? {
        if (shot != Shot.AUTO && shot != Shot.GROUP) return null
        val biggest = faces.maxOfOrNull { it.box.height } ?: return null
        // Much smaller faces are passers-by.
        val members = faces.filter { it.box.height >= biggest * 0.55f }
        return members.takeIf { it.size >= 2 || shot == Shot.GROUP }
    }

    private fun groupSubject(faces: List<Face>, frame: Frame): Subject {
        val box = Box(
            faces.minOf { it.box.left }, faces.minOf { it.box.top },
            faces.maxOf { it.box.right }, faces.maxOf { it.box.bottom },
        )
        val face = max(faces.map { it.box.height }.average().toFloat(), 0.01f)
        val ratio = max(box.width / 0.7f, face / 0.08f)
        val eyeY = faces.map { it.box.top + it.box.height * 0.35f }.average().toFloat()
        val lensLevelY = eyeY + face * 0.3f / FACE_M
        val halfW = box.width / ratio / 2
        val halfH = box.height / ratio / 2
        return Subject(
            shot = Shot.GROUP,
            box = box,
            target = Box(0.5f - halfW, GROUP_Y - halfH, 0.5f + halfW, GROUP_Y + halfH),
            sizeRatio = ratio,
            sizeTolerance = 0.25f,
            distanceM = FACE_M * frame.focal / face,
            minDistanceM = 1.5f,
            raiseM = (horizonY(frame) - lensLevelY) / face * FACE_M,
            raiseToleranceM = 0.25f,
            dx = box.centerX - 0.5f,
            dy = box.centerY - GROUP_Y,
        )
    }

    // --- Shared ---

    private fun horizonY(frame: Frame): Float {
        val pitch = frame.pitchDeg.coerceIn(-75f, 75f) * PI.toFloat() / 180
        return 0.5f + frame.focal * tan(pitch)
    }

    private fun lightTip(light: Light?): LightTip? = when {
        light == null -> null
        light.scene < 35 -> LightTip.TOO_DARK
        // Compared with the scene, not judged alone, so darker skin is not reported as bad light.
        light.face < 80 && light.scene - light.face > 60 -> LightTip.BACKLIT
        else -> null
    }

    /** A new instruction must hold for a moment before it replaces the one on screen. */
    private fun steady(next: Instruction, now: Long): Instruction {
        if (next.move == shown.move) {
            pending = null
            shown = next
        } else if (next.move != pending) {
            pending = next.move
            pendingSinceMs = now
        } else if (now - pendingSinceMs >= HOLD_MS) {
            pending = null
            shown = next
        }
        return shown
    }

    /**
     * @param span crown to the lowest point wanted in frame, in torso lengths
     * @param bottom where that lowest point should sit in the frame
     * @param lensBelowShoulder ideal lens height, in torso lengths below the shoulders
     */
    private class Spec(
        val span: Float,
        val bottom: Float,
        val lensBelowShoulder: Float,
        val heightToleranceM: Float,
        val minDistanceM: Float,
    ) {
        val torso get() = (bottom - TOP) / span
    }

    companion object {
        /** How much of a standing person a shot shows, from the crown down, in torso lengths. */
        fun spanInTorsos(shot: Shot): Float = SPECS.getValue(shot).span

        private const val HOLD_MS = 350L
        private const val LOST_MS = 700L
        private const val STEP_M = 0.7f
        private const val TOP = 0.10f
        private const val GROUP_Y = 0.34f

        // Average adult proportions. Everything but the two lengths in metres is in torso lengths.
        private const val TORSO_M = 0.49f
        private const val FACE_M = 0.20f
        private const val EYE_TO_CROWN = 0.24f
        private const val EYE_TO_SHOULDER = 0.40f
        private const val SHOULDER_WIDTH = 0.72f
        private const val ANKLE_TO_GROUND = 0.14f

        private val ZOOM_STEPS = listOf(2f, 3f)

        private val SPECS = mapOf(
            // Waist height keeps legs and torso in proportion.
            Shot.FULL_BODY to Spec(3.48f, 0.92f, 0.8f, 0.20f, 2.0f),
            // Cut at mid-thigh, never at a joint, from chest height.
            Shot.HALF_BODY to Spec(2.09f, 1f, 0.3f, 0.18f, 1.4f),
            // Eye level.
            Shot.CLOSE_UP to Spec(1.24f, 1f, -EYE_TO_SHOULDER, 0.12f, 1.1f),
        )
    }
}

/**
 * Focal length over frame height, for a lens with the given 35 mm equivalent on a 4:3 sensor.
 *
 * @param aspect width over height of the frame, which is the largest one of that shape the sensor holds
 */
fun focalOverHeight(equivalentMm: Float, aspect: Float): Float {
    val overLongSide = equivalentMm / 43.27f * 1.25f
    val longSideOverHeight = when {
        aspect <= 3f / 4 -> 1f
        aspect <= 1f -> aspect * 4 / 3
        aspect <= 4f / 3 -> 4f / 3
        else -> aspect
    }
    return overLongSide * longSideOverHeight
}
