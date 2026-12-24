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
        val hasFace = faces.any {
            val x = it.box.width / 2
            val y = it.box.height / 2
            body.eye.x in it.box.left - x..it.box.right + x && body.eye.y in it.box.top - y..it.box.bottom + y
        }
        val known = last?.takeIf { timeMs - lastMs <= FOLLOW_MS }
        val followed = known != null &&
            abs(known.eye.x - body.eye.x) < 0.12f && abs(known.eye.y - body.eye.y) < 0.12f &&
            body.shoulderWidth < known.shoulderWidth * 1.8f
        if (!hasFace && !followed) return null
        last = body
        lastMs = timeMs
        return body
    }

    private companion object {
        const val FOLLOW_MS = 700L
    }
}
