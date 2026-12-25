package io.github.jazztong.cocam.coach

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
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
    private val passed = mutableSetOf<Check>()
    private var judge = PoseJudge()
    private var judged: Posture? = null

    private var shown = Instruction(Move.STAND_HERE)
    private var pending: Instruction? = null
    private var pendingSinceMs = 0L
    private var highHorizon = true
    private var sunOnRight: Boolean? = null

    private val legsHidden = Latch()
    private val stance = Settled<Stance?>(null)
    private val busy = Latch()
    private val arranger = Arranger()
    private val dark = Latch()

    /**
     * @param shot AUTO to follow the plan and the size of the person, and to frame the place while nobody is there
     * @param poseTurn how often another posture was asked for
     */
    fun advise(frame: Frame, shot: Shot = Shot.AUTO, plan: Plan = Plan(), poseTurn: Int = 0): Advice {
        val light = frame.brightness ?: frame.light?.scene
        // Night mode takes the color out of a sunset.
        val isDark = dark.follow(light != null && light < (if (dark.value) 60 else 50) && frame.sunset == null, frame.timeMs)
        return advised(frame, shot, besideTheSun(plan, frame), poseTurn).copy(dark = isDark)
    }

    /** Nobody should stand in front of the sun, unless a plan from outside wants that. */
    private fun besideTheSun(plan: Plan, frame: Frame): Plan {
        val sun = frame.sunset?.sunX
        if (sun == null) {
            if (frame.sunset == null) sunOnRight = null
            return plan
        }
        val old = sunOnRight
        val right = if (old == null) sun > 0.5f else if (old) sun > 0.35f else sun > 0.65f
        sunOnRight = right
        return if (plan.shot != null) plan else plan.copy(placement = Placement.THIRDS, sideX = if (right) 1f / 3 else 2f / 3)
    }

    private fun advised(frame: Frame, shot: Shot, plan: Plan, poseTurn: Int): Advice {
        if (shot == Shot.VIEW) return view(frame, plan)
        // People far away belong to the place, unless a shot of people was asked for.
        val near = if (shot == Shot.AUTO) frame.copy(faces = frame.faces.filter { it.box.height >= PASSER_BY }) else frame
        val company = companyIn(near, shot)
        val group = groupIn(near.faces, shot)
        val together = company.size >= 2 || group != null
        val person = if (!together && shot != Shot.GROUP) smooth(near) else null
        // Too far away or turned too far for the detector of bodies.
        val figure = if (!together && person == null) company.firstOrNull()?.box else null
        if (!together) arranger.forget()
        if (!together && person == null && figure == null) {
            if (shot != Shot.AUTO) return invite(frame, shot, plan, poseTurn)
            val place = view(frame, plan)
            // Only a plan from outside asks for someone where nobody is.
            if (plan.shot == null || plan.shot == Shot.VIEW) return place
            return place.copy(withPerson = standing(frame, shot, plan, poseTurn, Instruction(Move.STAND_HERE)))
        }

        // Someone who looks well past the camera is busy with something, and should not be made to pose.
        val yaw = person?.let { near.faces.minByOrNull { face -> abs(face.box.centerX - it.eye.x) } }?.yawDeg
        val turnedAway = if (frame.body?.whole == true) true else busy.value
        val candid = when {
            person != null -> busy.follow(yaw?.let { abs(it) > CANDID_YAW } ?: turnedAway, frame.timeMs)
            company.isEmpty() -> false
            // From far away no face can be seen, whether they look or not.
            figure != null && figure.height < 0.4f -> false
            else -> busy.follow(near.faces.none { abs(it.yawDeg) <= CANDID_YAW }, frame.timeMs)
        }
        val held = person?.let { stance.follow(stanceOf(it, frame.aspect), frame.timeMs) }
        // Folded legs hide the feet from the detector, but on the ground they are not far from where it thinks.
        val whole = if (held == Stance.LOW && person.ankle == null) person.copy(ankle = person.feet) else person
        val subject = if (company.size >= 2) {
            companySubject(company, group, frame)
        } else if (group != null) {
            groupSubject(group, frame)
        } else if (figure != null) {
            figureSubject(figure, shot, plan, frame)
        } else {
            val wanted = shot.takeIf { it != Shot.AUTO } ?: plan.shot?.takeIf { it != Shot.VIEW }
            val picked = wanted ?: pickShot(person!!, plan.scene, frame)
            val resolved = when {
                held?.seated == true -> seated(picked, whole!!.ankle != null, asked = wanted != null)
                // They got up since ChatGPT looked.
                picked == Shot.SEATED -> if (person!!.ankle != null) Shot.FULL_BODY else Shot.UPPER_BODY
                else -> picked
            }
            personSubject(whole!!, resolved, if (candid && resolved != Shot.CLOSE_UP) lookRoom(yaw, plan) else targetX(resolved, plan), frame)
        }
        val posture = if (person != null || figure != null) postureFor(subject.shot, if (candid) plan.copy(natural = true) else plan, poseTurn, held) else null
        val actual = person?.takeIf { posture?.upright != false }?.let { poseOf(it, frame.aspect) }
            ?.let { if (held?.seated == true) it.armsAlone() else it }
        if (posture != judged) judge = PoseJudge()
        judged = posture
        val match = posture?.let { if (actual != null) judge.judge(it.pose, actual) else PoseMatch(it.pose, emptyMap()) }
        judgeAs(subject.shot)
        val headsApart = if (group != null) areApart(group) else company.size >= 2 && !candid && areUneven(company)
        val facesHidden = candid && company.size in 2..4 && company[0].box.height > 0.4f &&
            company.any { Company.faceOf(it.box, near.faces) == null }
        val judgedMove = evaluate(subject, frame, match, actual, candid)
        val slumped = candid && held == Stance.SITTING && posture == null
        val fitting = if (!together || candid) emptyList()
        else if (company.size >= 2) Arranger.fitting(company, plan.scene, plan.arrangements)
        else listOf(if (areSpread(group!!)) Arrangement.CLOSE_THE_GAPS else Arrangement.LEAN_IN)
        val arrangement = if (together) arranger.choose(fitting, poseTurn, frame.timeMs) else null
        val request = if (facesHidden) FACES else arrangement ?: if (headsApart) HEADS else if (slumped) SIT_UP else posture.takeIf { it?.upright == false || held?.seated == true }
        val right = judgedMove.move == Move.SHOOT
        val next = if (right && isAsking(request, frame.timeMs)) Instruction(Move.POSE) else judgedMove
        if (right && arrangement != null && request == arrangement && next.move == Move.SHOOT) arranger.wasAsked()
        val tip = lightTip(frame.light, dark.value)
        if (tip == null) passed += Check.LIGHT else passed -= Check.LIGHT
        score.rate(Check.LIGHT, if (tip == null) 1f else 0f)
        return Advice(
            instruction = steady(next, frame.timeMs),
            shot = subject.shot,
            scene = plan.scene,
            passed = passed.toSet(),
            lightTip = tip,
            subject = subject.box,
            target = subject.target,
            pose = match,
            posture = posture,
            tip = plan.tip,
            zoom = zoomFor(subject.shot, frame),
            candid = candid,
            stance = held,
            slumped = slumped,
            headsApart = headsApart,
            facesHidden = facesHidden,
            arrangement = arrangement,
            family = company.size >= 2 && Arranger.isFamily(company),
            score = score.read(ready = next.move == Move.SHOOT),
        )
    }

    /** The least zoom that lets the photographer stand far enough away for this shot. */
    private fun zoomFor(shot: Shot, frame: Frame): Float? {
        val spec = SPECS[shot] ?: return null
        val distanceAtOne = TORSO_M * frame.focal / frame.zoom / spec.torso
        val options = listOf(1f) + ZOOM_STEPS.filter { it <= frame.maxZoom }
        return options.firstOrNull { distanceAtOne * it >= spec.minDistanceM * 0.9f } ?: options.last()
    }

    /** The photographer chose a shot of a person who is not there yet: show where they should stand, and how. */
    private fun invite(frame: Frame, shot: Shot, plan: Plan, poseTurn: Int): Advice {
        passed.clear()
        score.forget()
        if (shot == Shot.GROUP) return Advice(steady(Instruction(Move.FIND_PERSON), frame.timeMs), shot, plan.scene)
        return standing(frame, shot, plan, poseTurn, steady(Instruction(Move.STAND_HERE), frame.timeMs))
    }

    private fun standing(frame: Frame, shot: Shot, plan: Plan, poseTurn: Int, instruction: Instruction): Advice {
        // Nobody sits there yet, and someone who is asked to stand somewhere stands.
        val resolved = (if (shot != Shot.AUTO) shot else plan.shot ?: plan.scene.standShot)
            .let { if (it == Shot.UPPER_BODY) Shot.HALF_BODY else if (it == Shot.SEATED) Shot.FULL_BODY else it }
        val spec = SPECS.getValue(resolved)
        val x = targetX(resolved, plan)
        val halfWidth = spec.torso * HALF_WIDTH / frame.aspect
        val posture = postureFor(resolved, plan, poseTurn)
        return Advice(
            instruction = instruction,
            shot = resolved,
            scene = plan.scene,
            target = Box(x - halfWidth, spec.top, x + halfWidth, spec.bottom),
            pose = posture?.let { PoseMatch(it.pose, emptyMap()) },
            posture = posture,
            tip = plan.tip,
            zoom = zoomFor(resolved, frame),
        )
    }

    /**
     * The place alone: level, the horizon on a third of the picture and the main sight on another. A sunset gets more
     * sky than land, and a closer look, because the sun is small and the land in front of it dark and empty. In a room
     * the phone stays upright, or the walls lean. Food, flowers and pets go in the middle, from a step back.
     */
    private fun view(frame: Frame, plan: Plan): Advice {
        passed.clear()
        judgeAs(Shot.VIEW)
        val levelOk = abs(frame.rollDeg) < if (shown.move == Move.SHOOT) 2f else 1.5f
        if (levelOk) passed += Check.LEVEL
        score.rate(Check.LEVEL, abs(frame.rollDeg), 1.5f, levelOk)

        val sunset = frame.sunset
        // What is seen beats what the tilt says, which is off when the zoom is not known.
        val horizon = sunset?.horizonY ?: horizonY(frame)
        if (horizon < 0.44f) highHorizon = true else if (horizon > 0.56f) highHorizon = false
        val skyFirst = plan.skyFirst ?: if (sunset != null) true else !highHorizon
        val thing = plan.thing.takeIf { sunset == null }
        val inRoom = plan.scene == Scene.INDOOR && plan.skyFirst == null && sunset == null
        val wantedZoom = 2f.takeIf { (sunset != null || thing != null) && frame.maxZoom >= it }
        val closer = if (wantedZoom != null && frame.zoomKnown && frame.zoom < wantedZoom * 0.9f) wantedZoom else null
        val size = if (closer != null) (frame.zoom / closer).coerceAtLeast(0.3f) else 1f
        // Among buildings or mountains the horizon is out of sight, and then it does not matter.
        val inSight = horizon in -0.1f..1.1f && thing == null
        val share = if (inRoom) 0.5f else if (skyFirst) 2f / 3 else 1f / 3
        val top = if (inSight) horizon - size * share else (1 - size) / 2
        val sunSide = when {
            plan.shot != null || sunset == null -> plan.sideX
            sunOnRight == true -> 2f / 3
            else -> 1f / 3
        }
        val sight = frame.sightX ?: sunset?.sunX
        val left = sight?.let { it - size * if (plan.shot != null && plan.placement == Placement.CENTER) 0.5f else sunSide }
            ?: ((1 - size) / 2)
        val dx = left + size / 2 - 0.5f
        val dy = top + size / 2 - 0.5f
        val aimOk = max(abs(dx), abs(dy)) < if (shown.move == Move.SHOOT) 0.09f else 0.06f
        if (aimOk) passed += Check.AIM
        score.rate(Check.AIM, max(abs(dx), abs(dy)), 0.06f, aimOk)

        val next = when {
            !levelOk -> if (frame.rollDeg > 0) Move.ROTATE_CLOCKWISE else Move.ROTATE_COUNTERCLOCKWISE
            // Coming closer must not lose what it is about.
            closer != null && max(abs(dx), abs(dy)) < 0.2f -> Move.ZOOM_IN
            aimOk -> Move.SHOOT
            abs(dx) >= abs(dy) -> if (dx > 0) Move.AIM_RIGHT else Move.AIM_LEFT
            else -> if (dy > 0) Move.AIM_DOWN else Move.AIM_UP
        }
        return Advice(
            instruction = steady(Instruction(next, if (next == Move.ZOOM_IN) closer!! else 0f), frame.timeMs),
            shot = Shot.VIEW,
            scene = plan.scene,
            passed = passed.toSet(),
            tip = plan.tip,
            view = Box(left, top, left + size, top + size),
            zoom = wantedZoom,
            sunset = sunset != null,
            skyFirst = skyFirst.takeIf { inSight && !inRoom },
            thing = thing,
            score = score.read(ready = next == Move.SHOOT),
        )
    }

    private var requested: Any? = null
    private var requestedMs = 0L

    /** Whether to spend a moment on asking for this, now that the picture itself is right. */
    private fun isAsking(request: Any?, now: Long): Boolean {
        if (request != requested) {
            requested = request
            requestedMs = now
        }
        return request != null && now - requestedMs < ASK_MS
    }

    /** Heads of an adult and a child, or of someone standing beside someone who sits. Larger groups have rows. */
    private fun areApart(faces: List<Face>): Boolean {
        val heights = faces.map { it.box.centerY }
        return faces.size <= 4 && heights.max() - heights.min() > 1.8f * faces.map { it.box.height }.average()
    }

    /** More than a person fits between two of them. */
    private fun areSpread(faces: List<Face>): Boolean {
        val gaps = faces.map { it.box.centerX }.sorted().zipWithNext { a, b -> b - a }
        return gaps.isNotEmpty() && gaps.max() > 4f * faces.map { it.box.width }.average()
    }

    /** Someone who sits is shown down to the feet or cut at the table, but never through the legs. */
    private fun seated(shot: Shot, feet: Boolean, asked: Boolean) = when (shot) {
        Shot.CLOSE_UP, Shot.UPPER_BODY -> if (feet && !asked && shot == Shot.UPPER_BODY) Shot.SEATED else shot
        Shot.HALF_BODY -> if (feet && !asked) Shot.SEATED else Shot.UPPER_BODY
        else -> if (feet) Shot.SEATED else Shot.UPPER_BODY
    }

    private fun Pose.armsAlone(): Pose {
        fun Side.arm() = copy(hip = null, knee = null, ankle = null)
        return Pose(left.arm(), right.arm())
    }

    private fun postureFor(shot: Shot, plan: Plan, turn: Int, stance: Stance? = null): Posture? {
        val fitting = (plan.postures + Posture.entries).distinct().filter { it.suits(shot, stance ?: Stance.STANDING) }
        // Null leaves them as they are. That comes first where little of the body shows, elsewhere last.
        val natural = plan.natural || shot == Shot.CLOSE_UP || shot == Shot.UPPER_BODY && stance?.seated != true || stance == Stance.LEANING
        val options = if (natural) listOf(null) + fitting else fitting + null
        return options[turn % options.size]
    }

    /** A face alone looks best in the middle; anything wider can share the frame with the place. */
    private fun targetX(shot: Shot, plan: Plan) =
        if (plan.placement == Placement.CENTER || shot == Shot.CLOSE_UP) 0.5f else plan.sideX

    /** More space on the side they look to. */
    private fun lookRoom(yaw: Float?, plan: Plan): Float {
        if (yaw != null && abs(yaw) > CANDID_YAW) lookingRight = yaw > 0
        return when (lookingRight) {
            null -> plan.sideX
            true -> 1f / 3
            false -> 2f / 3
        }
    }

    private var lookingRight: Boolean? = null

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

    private val score = Score()
    private var scored: Shot? = null

    /** Another kind of picture has other checks, so its score starts afresh. */
    private fun judgeAs(shot: Shot) {
        if (shot != scored) score.forget()
        scored = shot
    }

    private fun evaluate(s: Subject, frame: Frame, match: PoseMatch?, actual: Pose?, candid: Boolean): Instruction {
        val wantedDistance = s.distanceM * s.sizeRatio
        val betterZoom = betterZoom(wantedDistance, s.minDistanceM, frame)
        val sizeError = max(s.sizeRatio, 1 / s.sizeRatio)
        val distanceOk = check(Check.DISTANCE, sizeError - 1, s.sizeTolerance) && betterZoom == null
        if (!distanceOk) passed -= Check.DISTANCE
        if (betterZoom != null) score.rate(Check.DISTANCE, 0f)
        val heightOk = check(Check.HEIGHT, abs(s.raiseM), s.raiseToleranceM)
        val levelOk = check(Check.LEVEL, abs(frame.rollDeg), 2.5f)
        val aimOk = check(Check.AIM, max(abs(s.dx), abs(s.dy)), 0.06f)

        val wrongLimb = match?.limbs?.entries?.firstOrNull { !it.value }?.key
        if (wrongLimb == null) passed += Check.POSE else passed -= Check.POSE
        score.rate(Check.POSE, match?.limbs?.values?.takeIf { it.isNotEmpty() }?.let { limbs -> limbs.count { it }.toFloat() / limbs.size } ?: 1f)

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
            wrongLimb != null && actual != null -> askToMove(wrongLimb, match.pose, actual)
            // Looking down at something, their eyes seem shut.
            !candid && frame.faces.any { (it.eyesOpen ?: 1f) < 0.3f } -> Instruction(Move.WAIT_FOR_EYES)
            else -> Instruction(Move.SHOOT)
        }
    }

    private fun askToMove(limb: Limb, wanted: Pose, actual: Pose): Instruction {
        fun drop(pose: Pose) = pose.side(limb.onLeft).bone(limb.bone)!!.let { (from, to) -> to.y - from.y }
        val move = when (limb.bone) {
            Bone.UPPER_ARM -> if (drop(wanted) < drop(actual)) Move.RAISE_ARM else Move.LOWER_ARM
            Bone.FOREARM -> Move.BEND_ELBOW
            Bone.THIGH, Bone.SHIN -> Move.MOVE_LEG
        }
        return Instruction(move, limb = limb)
    }

    /** A check that has passed gets some slack before it fails again, so ticks do not flicker. */
    private fun check(check: Check, error: Float, tolerance: Float): Boolean {
        val ok = error <= if (check in passed) tolerance * 1.4f else tolerance
        if (ok) passed += check else passed -= check
        score.rate(check, error, tolerance, ok)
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
        val seen = frame.body?.let { body ->
            val face = frame.faces.firstOrNull { body.eye.x in it.box.left..it.box.right && body.eye.y in it.box.top..it.box.bottom }
            body.copy(faceHeight = face?.box?.height)
        } ?: frame.faces.maxByOrNull { it.box.height }?.let(::bodyFromFace)
        val old = body
        if (seen == null) {
            if (frame.timeMs - lastSeenMs > LOST_MS) {
                body = null
                for (latch in listOf(legsHidden, stance, busy)) latch.forget()
                lookingRight = null
            }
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
        left = b.left?.let { blend(a.left ?: it, it) },
        right = b.right?.let { blend(a.right ?: it, it) },
        faceHeight = b.faceHeight?.let { blend(a.faceHeight ?: it, it) } ?: a.faceHeight,
        knees = b.knees?.let { blend(a.knees ?: it, it) },
        feet = b.feet?.let { blend(a.feet ?: it, it) },
        whole = b.whole,
    )

    private fun blend(a: Side, b: Side): Side {
        fun mix(old: Pt?, new: Pt?) = new?.let { blend(old ?: it, it) }
        return Side(
            blend(a.shoulder, b.shoulder), mix(a.elbow, b.elbow), mix(a.wrist, b.wrist),
            mix(a.hip, b.hip), mix(a.knee, b.knee), mix(a.ankle, b.ankle),
        )
    }

    private fun blend(a: Pt, b: Pt) = Pt(blend(a.x, b.x), blend(a.y, b.y))
    private fun blend(a: Float, b: Float) = a + (b - a) * 0.4f

    private fun pickShot(b: Body, scene: Scene, frame: Frame): Shot {
        // A zoom that the app chose says nothing about the shot that the photographer wants.
        val torso = torsoOf(b) * frame.chosenZoom / frame.zoom
        val best = SIZES.minBy { misfit(torso, it) }
        if (misfit(torso, best) * 1.15f < misfit(torso, autoShot)) autoShot = best
        if (b.left != null && autoShot != Shot.CLOSE_UP) {
            // Behind a table or cut off there are no feet to show.
            val noFeet = legsHidden.follow(b.ankle == null, frame.timeMs)
            if (noFeet && autoShot == Shot.FULL_BODY) return Shot.UPPER_BODY
        }
        return if (autoShot == Shot.FULL_BODY && scene.standShot == Shot.SCENIC) Shot.SCENIC else autoShot
    }

    private fun personSubject(b: Body, shot: Shot, targetX: Float, frame: Frame): Subject {
        val whole = shot == Shot.FULL_BODY || shot == Shot.SCENIC || shot == Shot.SEATED
        val spec = SPECS.getValue(shot)
        val torso = torsoOf(b)
        val top = b.eye.y - torso * EYE_TO_CROWN
        val bottom = if (whole && b.ankle != null) {
            b.ankle.y + torso * ANKLE_TO_GROUND
        } else {
            top + torso * spec.span
        }
        val span = max(bottom - top, 0.02f)
        val distance = TORSO_M * frame.focal / torso
        val filled = span / (spec.bottom - spec.top)
        // Folded up, someone is small. There may be no room to zoom and step back, so they need not fill the picture.
        val ratio = if (shot == Shot.SEATED) max(filled, min(1f, spec.minDistanceM / distance)) else filled
        val middle = (spec.top + spec.bottom) / 2
        // Knees reach far to one side or both.
        val across = if (shot == Shot.SEATED) {
            listOfNotNull(b.left?.shoulder, b.right?.shoulder, b.left?.knee, b.right?.knee, b.knees, b.feet).map { it.x }
        } else emptyList()
        val reach = if (across.isEmpty()) 0f else (across.max() - across.min()) / 2 + torso * 0.15f / frame.aspect
        val halfWidth = max(torso * HALF_WIDTH / frame.aspect, reach)
        val x = if (across.isEmpty()) (b.eye.x + b.shoulder.x) / 2 else (across.max() + across.min()) / 2
        val lensLevelY = b.shoulder.y + torso * spec.lensBelowShoulder
        return Subject(
            shot = shot,
            box = Box(x - halfWidth, top, x + halfWidth, bottom),
            target = Box(targetX - halfWidth / ratio, middle - span / ratio / 2, targetX + halfWidth / ratio, middle + span / ratio / 2),
            sizeRatio = ratio,
            sizeTolerance = if (shot == Shot.UPPER_BODY || shot == Shot.SEATED) 0.35f else 0.15f,
            distanceM = distance,
            minDistanceM = spec.minDistanceM,
            raiseM = (horizonY(frame) - lensLevelY) / torso * TORSO_M,
            raiseToleranceM = spec.heightToleranceM,
            dx = x - targetX,
            dy = if (whole) (top + bottom - spec.top - spec.bottom) / 2 else top - spec.top,
        )
    }

    // --- Group ---

    private var company = emptyList<Someone>()
    private var companyMs = 0L

    /** Who the picture is about. They stay for a moment when the detector misses one. */
    private fun companyIn(frame: Frame, shot: Shot): List<Someone> {
        val now = Company.of(frame.everyone, frame.faces)
        if (now.size >= company.size || frame.timeMs - companyMs > LOST_MS) {
            company = now
            companyMs = frame.timeMs
        }
        return if (shot == Shot.AUTO || shot == Shot.GROUP) company else company.take(1)
    }

    /** As with a child beside an adult, both standing on the same ground. */
    private fun areUneven(company: List<Someone>): Boolean {
        val people = company.map { it.box }
        val tall = people.maxOf { it.height }
        val level = people.maxOf { it.bottom } - people.minOf { it.bottom } < tall * 0.2f
        return people.size <= 4 && level && people.maxOf { it.top } - people.minOf { it.top } > tall * 0.3f
    }

    /** All of them, with a little room on every side. Someone cut off at the legs stays that way. */
    private fun companySubject(company: List<Someone>, faces: List<Face>?, frame: Frame): Subject {
        val people = company.map { it.box }
        val boxes = people + faces.orEmpty().map { it.box }
        val box = Box(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
        val whole = box.height <= WHOLE || box.bottom < 0.98f
        val ratio = max(box.width / 0.86f, if (whole) box.height / WHOLE else 0f)
        // The feet have the ground below them, or else the heads have a little air above.
        val bottom = if (whole) 0.94f else COMPANY_TOP + box.height / ratio
        val half = box.width / ratio / 2
        val tallest = company.maxBy { it.box.height }
        val meters = (if (tallest.stance?.seated == true) SEATED_M else STANDING_M) / tallest.box.height
        // The height of the chest of the smallest one.
        val low = people.maxBy { it.top }
        val lensLevelY = low.top + min(low.height, 1 - low.top) * 0.3f
        return Subject(
            shot = Shot.GROUP,
            box = box,
            target = Box(0.5f - half, bottom - box.height / ratio, 0.5f + half, bottom),
            sizeRatio = ratio,
            // Cut off is worse than small, which may be meant to show the place.
            sizeTolerance = if (ratio > 1) 0.1f else 0.5f,
            distanceM = meters * frame.focal,
            minDistanceM = 1f,
            raiseM = (horizonY(frame) - lensLevelY) * meters,
            raiseToleranceM = 0.35f,
            dx = box.centerX - 0.5f,
            dy = if (whole) box.bottom - 0.94f + (box.height / ratio - box.height) / 2 else box.top - COMPANY_TOP,
        )
    }

    /** One person of whom only the outline is known. */
    private fun figureSubject(box: Box, asked: Shot, plan: Plan, frame: Frame): Subject {
        val shot = when (asked.takeIf { it != Shot.AUTO } ?: plan.shot) {
            Shot.SCENIC -> Shot.SCENIC
            null, Shot.VIEW -> if (box.height > 0.45f) Shot.FULL_BODY else Shot.SCENIC
            else -> Shot.FULL_BODY
        }
        val spec = SPECS.getValue(shot)
        val x = targetX(shot, plan)
        val ratio = box.height / (spec.bottom - spec.top)
        val meters = STANDING_M / box.height
        val half = box.width / ratio / 2
        return Subject(
            shot = shot,
            box = box,
            target = Box(x - half, spec.top, x + half, spec.bottom),
            sizeRatio = ratio,
            sizeTolerance = 0.25f,
            distanceM = meters * frame.focal,
            minDistanceM = spec.minDistanceM,
            raiseM = (horizonY(frame) - (box.top + box.height * 0.45f)) * meters,
            raiseToleranceM = 0.4f,
            dx = box.centerX - x,
            dy = (box.top + box.bottom - spec.top - spec.bottom) / 2,
        )
    }

    private fun groupIn(faces: List<Face>, shot: Shot): List<Face>? {
        if (shot != Shot.AUTO && shot != Shot.GROUP) return null
        val members = mainFaces(faces)
        if (members.isEmpty()) return null
        return members.takeIf { it.size >= 2 || shot == Shot.GROUP }
    }

    private fun groupSubject(faces: List<Face>, frame: Frame): Subject {
        val box = Box(
            faces.minOf { it.box.left }, faces.minOf { it.box.top },
            faces.maxOf { it.box.right }, faces.maxOf { it.box.bottom },
        )
        val face = max(faces.map { it.box.height }.average().toFloat(), 0.01f)
        val ratio = max(box.width / 0.7f, face / 0.08f)
        val eyes = faces.map { it.box.top + it.box.height * 0.35f }
        // Beside an adult, a child is not looked down on.
        val eyeY = if (areApart(faces)) eyes.max() else eyes.average().toFloat()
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

    private fun lightTip(light: Light?, dark: Boolean): LightTip? = when {
        light == null -> null
        // At night a lamp can still light the face.
        dark && light.face < 70 -> LightTip.TOO_DARK
        // Compared with the scene, not judged alone, so darker skin is not reported as bad light.
        light.face < 80 && light.scene - light.face > 60 -> LightTip.BACKLIT
        else -> null
    }

    /** A new instruction, or another number in it, must hold for a moment before it replaces the one on screen. */
    private fun steady(next: Instruction, now: Long): Instruction {
        if (next == shown) {
            pending = null
        } else if (next != pending) {
            pending = next
            pendingSinceMs = now
        } else if (now - pendingSinceMs >= HOLD_MS) {
            pending = null
            shown = next
        }
        return shown
    }

    /**
     * @param span crown to the lowest point wanted in frame, in torso lengths
     * @param top where the crown should sit in the frame
     * @param bottom where that lowest point should sit in the frame
     * @param lensBelowShoulder ideal lens height, in torso lengths below the shoulders
     */
    private class Spec(
        val span: Float,
        val bottom: Float,
        val lensBelowShoulder: Float,
        val heightToleranceM: Float,
        val minDistanceM: Float,
        val top: Float = 0.10f,
    ) {
        val torso get() = (bottom - top) / span
    }

    companion object {
        /** How much of a standing person a shot shows, from the crown down, in torso lengths. */
        fun spanInTorsos(shot: Shot): Float = SPECS.getValue(shot).span

        /** The best height for the lens, from 0 at the crown of a standing person to 1 at the feet. */
        fun lensHeight(shot: Shot): Float {
            val spec = SPECS[shot] ?: SPECS.getValue(Shot.HALF_BODY)
            return (EYE_TO_CROWN + EYE_TO_SHOULDER + spec.lensBelowShoulder) / SPECS.getValue(Shot.FULL_BODY).span
        }

        /** The person's limbs in torso lengths around the shoulders. */
        private fun poseOf(b: Body, aspect: Float): Pose? {
            val torso = torsoOf(b)
            val scale = { p: Pt -> Pt((p.x - b.shoulder.x) * aspect / torso, (p.y - b.shoulder.y) / torso) }
            return Pose((b.left ?: return null).map(scale), (b.right ?: return null).map(scale))
        }

        /** Much smaller faces are passers-by. */
        private fun mainFaces(faces: List<Face>): List<Face> {
            val biggest = faces.maxOfOrNull { it.box.height } ?: return emptyList()
            return faces.filter { it.box.height >= biggest * 0.55f }
        }

        private fun misfit(torso: Float, shot: Shot) =
            SPECS.getValue(shot).let { max(torso / it.torso, it.torso / torso) }

        /** Close up, the face can be found when the shoulders cannot. */
        private fun bodyFromFace(face: Face): Body {
            val torso = face.box.height * TORSO_M / FACE_M
            val eye = Pt(face.box.centerX, face.box.top + face.box.height * 0.35f)
            return Body(eye, Pt(eye.x, eye.y + torso * EYE_TO_SHOULDER), torso * SHOULDER_WIDTH, faceHeight = face.box.height)
        }

        /** How someone holds themselves, null when that is not clear. */
        fun stanceOf(b: Body, aspect: Float) = Stance.of(b, torsoOf(b), aspect)

        private fun torsoOf(b: Body): Float {
            val fromHead = (b.shoulder.y - b.eye.y) / EYE_TO_SHOULDER
            val fromWidth = b.shoulderWidth / SHOULDER_WIDTH
            // Sitting or bending shortens the torso on screen; the shoulders put a floor under it.
            val measured = b.hip?.let { max(it.y - b.shoulder.y, fromWidth * 0.8f) }
            // From the side the shoulders look narrow, and hips behind a table are a guess. The face is not.
            val fromFace = (b.faceHeight ?: 0f) * TORSO_M / FACE_M * 0.8f
            return max(measured ?: max(fromHead, fromWidth), max(fromFace, 0.02f))
        }

        /** Long enough to say it and see them move. */
        private const val ASK_MS = 5000L
        private const val HEADS = "heads"
        private const val SIT_UP = "sit up"
        private const val FACES = "faces"

        /** How much of the height a group from head to feet may take. */
        private const val WHOLE = 0.84f
        private const val COMPANY_TOP = 0.08f

        /** Between adults and children, and those who bend or sit. */
        private const val STANDING_M = 1.4f
        private const val SEATED_M = 1.1f
        private const val HOLD_MS = 350L
        private const val LOST_MS = 700L
        private const val CANDID_YAW = 30f
        private const val STEP_M = 0.7f
        private const val HALF_WIDTH = 0.55f
        private const val GROUP_Y = 0.34f

        /** The height of a face, half of what it should be in the smallest picture of a group. */
        private const val PASSER_BY = 0.04f

        // Average adult proportions. Everything but the two lengths in metres is in torso lengths.
        private const val TORSO_M = 0.49f
        private const val FACE_M = 0.20f
        private const val EYE_TO_CROWN = 0.24f
        private const val EYE_TO_SHOULDER = 0.40f
        private const val SHOULDER_WIDTH = 0.72f
        private const val ANKLE_TO_GROUND = 0.14f

        private val ZOOM_STEPS = listOf(2f, 3f)

        private val SIZES = listOf(Shot.FULL_BODY, Shot.HALF_BODY, Shot.CLOSE_UP)

        private val SPECS = mapOf(
            Shot.SCENIC to Spec(3.48f, 0.93f, 0.8f, 0.20f, 2.0f, top = 0.40f),
            // Waist height keeps legs and torso in proportion.
            Shot.FULL_BODY to Spec(3.48f, 0.92f, 0.8f, 0.20f, 2.0f),
            // Head to waist with room for the place around them, from chest height.
            // It is mostly used at tables, where there is no room to stand back.
            Shot.UPPER_BODY to Spec(1.6f, 0.84f, 0.2f, 0.25f, 0.7f, top = 0.28f),
            // From the height of their chest, for which the photographer has to come down.
            Shot.SEATED to Spec(2.9f, 0.90f, 0.3f, 0.25f, 0.9f, top = 0.16f),
            // Cut at mid-thigh, never at a joint, from chest height.
            Shot.HALF_BODY to Spec(2.09f, 1f, 0.3f, 0.18f, 1.4f),
            // Eye level.
            Shot.CLOSE_UP to Spec(1.24f, 1f, -EYE_TO_SHOULDER, 0.12f, 1.1f),
        )
    }
}

/** Follows something that has to last for a moment, so one odd frame changes nothing. */
internal open class Settled<T>(private val start: T) {
    var value = start
        private set
    private var known = false
    private var sinceMs = 0L

    fun follow(now: T, timeMs: Long): T {
        if (now == value && known) sinceMs = timeMs
        else if (!known || timeMs - sinceMs >= 700) {
            value = now
            known = true
            sinceMs = timeMs
        }
        return value
    }

    fun forget() {
        value = start
        known = false
    }
}

private class Latch : Settled<Boolean>(false)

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
