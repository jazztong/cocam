package io.github.jazztong.cocam.coach

import kotlin.math.abs

/**
 * Body detection finds people in car doors and folded coats, so a body only counts once a face was seen on it.
 * After that it may turn away, for as long as it is followed.
 */
class PersonFilter {
    private var last: Body? = null
    private var lastMs = 0L

    fun check(body: Body?, faces: List<Face>, timeMs: Long): Body? {
        if (body == null) return null
        val face = faces.firstOrNull {
            val x = it.box.width / 2
            val y = it.box.height / 2
            body.eye.x in it.box.left - x..it.box.right + x && body.eye.y in it.box.top - y..it.box.bottom + y
        }
        val known = last?.takeIf { timeMs - lastMs <= FOLLOW_MS }
        val followed = known != null &&
            abs(known.eye.x - body.eye.x) < 0.12f && abs(known.eye.y - body.eye.y) < 0.12f &&
            body.shoulderWidth < known.shoulderWidth * 1.8f
        if (face == null && !followed) return null
        last = body
        lastMs = timeMs
        return if (face != null && hasInventedLegs(body, face)) withoutLegs(body) else body
    }

    /** When a picture ends at the waist, the detector may squeeze hips and legs into it all the same. */
    private fun hasInventedLegs(body: Body, face: Face): Boolean {
        val hip = body.hip ?: return false
        return hip.y - body.shoulder.y < face.box.height * TORSO_IN_FACES * 0.6f
    }

    private fun withoutLegs(body: Body): Body {
        fun Side.cut() = copy(hip = null, knee = null, ankle = null)
        return body.copy(hip = null, ankle = null, left = body.left?.cut(), right = body.right?.cut())
    }

    private companion object {
        const val FOLLOW_MS = 700L
        const val TORSO_IN_FACES = 2.45f
    }
}
