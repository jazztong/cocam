package io.github.jazztong.cocam.coach

import kotlin.math.abs

/**
 * Body detection finds people in car doors and folded coats, so a body only counts once a face was seen on it,
 * when all of it is in view from head to feet, or when the detector of people agrees. After that it may turn away, for as long as it is followed.
 */
class PersonFilter {
    private var last: Body? = null
    private var lastMs = 0L

    fun check(body: Body?, faces: List<Face>, timeMs: Long, everyone: List<Someone> = emptyList()): Body? {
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
        // The largest one only: the detector of bodies sometimes prefers a passer-by.
        val main = everyone.maxByOrNull { it.box.width * it.box.height }?.box
        val seen = body.hip != null && main != null && main.height > 0.3f &&
            main.holds(body.eye) && main.holds(body.shoulder) && main.holds(body.hip)
        if (face == null && !followed && !body.whole && !seen) return null
        last = body
        lastMs = timeMs
        return if (face == null) body else withoutInventedLegs(body, face.box.height)
    }

    private fun Box.holds(at: Pt) = at.x in left..right && at.y in top..bottom

    /** When a picture ends at the waist, the detector may squeeze hips and legs into it all the same. */
    private fun withoutInventedLegs(body: Body, faceHeight: Float): Body {
        // Feet well above the lower edge are real, however short the rest looks, as with a child that bends over a table.
        if (body.feet != null && body.feet.y < 0.88f) return body
        fun Pt.ifReal(faces: Float) = takeIf { y - body.shoulder.y > faceHeight * faces }
        fun Side.checked() =
            copy(hip = hip?.ifReal(HIP), knee = knee?.ifReal(KNEE), ankle = ankle?.ifReal(ANKLE))
        return body.copy(
            hip = body.hip?.ifReal(HIP), ankle = body.ankle?.ifReal(ANKLE),
            knees = body.knees?.ifReal(KNEE), feet = body.feet?.ifReal(ANKLE),
            left = body.left?.checked(), right = body.right?.checked(),
        )
    }

    private companion object {
        const val FOLLOW_MS = 700L

        // How far below the shoulders each must at least be, in face heights. Sitting people come close.
        const val HIP = 1.4f
        const val KNEE = 2.2f
        const val ANKLE = 3.3f
    }
}
