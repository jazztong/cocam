package io.github.jazztong.cocam.coach

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The joints on one side of a body. Sides are as seen on screen, not the person's own left and right. */
data class Side(
    val shoulder: Pt,
    val elbow: Pt? = null,
    val wrist: Pt? = null,
    val hip: Pt? = null,
    val knee: Pt? = null,
    val ankle: Pt? = null,
) {
    fun map(change: (Pt) -> Pt) = Side(
        change(shoulder), elbow?.let(change), wrist?.let(change), hip?.let(change), knee?.let(change), ankle?.let(change),
    )

    fun bone(bone: Bone): Pair<Pt, Pt>? {
        val (from, to) = when (bone) {
            Bone.UPPER_ARM -> shoulder to elbow
            Bone.FOREARM -> elbow to wrist
            Bone.THIGH -> hip to knee
            Bone.SHIN -> knee to ankle
        }
        return if (from != null && to != null) from to to else null
    }
}

enum class Bone { UPPER_ARM, FOREARM, THIGH, SHIN }

data class Limb(val bone: Bone, val onLeft: Boolean)

/**
 * A posture to copy. Points are in torso lengths from the middle of the shoulders, y downwards, so a
 * pose fits a person of any size.
 */
data class Pose(val left: Side, val right: Side) {
    fun mirrored(): Pose {
        val flip = { p: Pt -> Pt(-p.x, p.y) }
        return Pose(right.map(flip), left.map(flip))
    }

    fun side(onLeft: Boolean) = if (onLeft) left else right
}

/** @param limbs true when a limb matches, false when it does not, absent when it cannot be judged */
data class PoseMatch(val pose: Pose, val limbs: Map<Limb, Boolean>)

/** Built-in postures. Angles are in degrees from hanging straight down, positive towards screen right. */
enum class Posture(val pose: Pose, val shots: Set<Shot>) {
    WEIGHT_ON_ONE_LEG(
        pose(armL = -14f to 2f, armR = 12f to -8f, legL = -13f to -4f, legR = 1f to 0f, hipShift = 0.06f),
        setOf(Shot.FULL_BODY),
    ),
    HAND_ON_HIP(
        pose(armL = -10f to 2f, armR = 44f to -56f, legL = -12f to -3f, legR = 2f to 0f, hipShift = 0.06f),
        setOf(Shot.FULL_BODY, Shot.HALF_BODY),
    ),
    HANDS_IN_POCKETS(
        pose(armL = -20f to 16f, armR = 20f to -16f, legL = -6f to -2f, legR = 6f to 2f),
        setOf(Shot.FULL_BODY, Shot.HALF_BODY),
    ),
    ARMS_CROSSED(
        pose(armL = -10f to 98f, armR = 10f to -104f, legL = -4f to -1f, legR = 6f to 2f),
        setOf(Shot.FULL_BODY, Shot.UPPER_BODY, Shot.HALF_BODY),
    ),
    WALKING(
        pose(armL = -16f to -2f, armR = 16f to 24f, legL = -9f to -4f, legR = 12f to -12f),
        setOf(Shot.FULL_BODY),
    ),
    ANKLES_CROSSED(
        pose(armL = -10f to 4f, armR = 10f to -4f, legL = 4f to 16f, legR = 0f to -16f),
        setOf(Shot.FULL_BODY),
    ),
    HAND_TO_CHIN(
        pose(armL = -12f to 92f, armR = 22f to -143f, legL = -5f to -1f, legR = 5f to 1f),
        setOf(Shot.UPPER_BODY, Shot.HALF_BODY, Shot.CLOSE_UP),
    ),
    /** Also at a table, with the arms resting on it. */
    HANDS_TOGETHER(
        pose(armL = -14f to 68f, armR = 14f to -68f, legL = -4f to -1f, legR = 4f to 1f),
        setOf(Shot.UPPER_BODY, Shot.HALF_BODY),
    );

    fun suits(shot: Shot) = (if (shot == Shot.SCENIC) Shot.FULL_BODY else shot) in shots
}

private const val SHOULDER_HALF = 0.34f
private const val HIP_HALF = 0.17f
private const val UPPER_ARM = 0.60f
private const val FOREARM = 0.52f
private const val THIGH = 0.84f
private const val SHIN = 0.86f

/** Each pair holds the angle of the upper and the lower bone. */
private fun pose(
    armL: Pair<Float, Float>, armR: Pair<Float, Float>,
    legL: Pair<Float, Float>, legR: Pair<Float, Float>,
    hipShift: Float = 0f,
): Pose {
    fun side(sign: Int, arm: Pair<Float, Float>, leg: Pair<Float, Float>): Side {
        val shoulder = Pt(sign * SHOULDER_HALF, 0f)
        val elbow = shoulder.move(arm.first, UPPER_ARM)
        val hip = Pt(sign * HIP_HALF + hipShift, 1f)
        val knee = hip.move(leg.first, THIGH)
        return Side(shoulder, elbow, elbow.move(arm.second, FOREARM), hip, knee, knee.move(leg.second, SHIN))
    }
    return Pose(side(-1, armL, legL), side(1, armR, legR))
}

private fun Pt.move(degrees: Float, length: Float): Pt {
    val a = degrees * PI.toFloat() / 180
    return Pt(x + sin(a) * length, y + cos(a) * length)
}

/** Compares a person with a pose, limb by limb. Either way round counts: a mirrored pose looks as good. */
internal class PoseJudge {
    private var flipped = false
    private val matched = mutableSetOf<Limb>()

    fun judge(wanted: Pose, actual: Pose): PoseMatch {
        val mirror = wanted.mirrored()
        val current = if (flipped) mirror else wanted
        val other = if (flipped) wanted else mirror
        if (error(other, actual) * 1.2f < error(current, actual)) {
            flipped = !flipped
            matched.clear()
        }
        val pose = if (flipped) mirror else wanted
        val limbs = buildMap {
            for (limb in LIMBS) {
                val off = difference(pose, actual, limb) ?: continue
                val ok = off <= if (limb in matched) TOLERANCE * 1.3f else TOLERANCE
                if (ok) matched += limb else matched -= limb
                put(limb, ok)
            }
        }
        return PoseMatch(pose, limbs)
    }

    private fun error(pose: Pose, actual: Pose) = LIMBS.sumOf { (difference(pose, actual, it) ?: 0f).toDouble() }.toFloat()

    companion object {
        private const val TOLERANCE = 27f
        private val LIMBS = Bone.entries.flatMap { listOf(Limb(it, true), Limb(it, false)) }

        fun difference(pose: Pose, actual: Pose, limb: Limb): Float? {
            val a = angle(pose, limb) ?: return null
            val b = angle(actual, limb) ?: return null
            return abs((a - b + 540) % 360 - 180)
        }

        /** Null for a limb that is hidden, or that points at the camera and so has no clear direction. */
        private fun angle(pose: Pose, limb: Limb): Float? {
            val (from, to) = pose.side(limb.onLeft).bone(limb.bone) ?: return null
            val dx = to.x - from.x
            val dy = to.y - from.y
            if (hypot(dx, dy) < 0.22f) return null
            return atan2(dx, dy) * 180 / PI.toFloat()
        }
    }
}
