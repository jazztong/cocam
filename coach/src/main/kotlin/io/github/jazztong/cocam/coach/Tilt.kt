package io.github.jazztong.cocam.coach

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** @param yawDeg which way the camera points, clockwise from any fixed direction; null when unknown */
data class Tilt(val rollDeg: Float, val pitchDeg: Float, val yawDeg: Float? = null) {
    companion object {
        /**
         * Which side of the phone is up, counted like `Surface.ROTATION_*`. Keeps [current] while the phone lies
         * flat or is held at an angle in between.
         */
        fun quarterTurns(x: Float, y: Float, z: Float, current: Int): Int {
            if (hypot(x, y) < 0.35f * sqrt(x * x + y * y + z * z)) return current
            val degrees = atan2(x, y) * 180 / PI.toFloat()
            val nearest = (degrees / 90).roundToInt()
            return if (abs(degrees - nearest * 90) < 35) nearest.mod(4) else current
        }

        /**
         * From an Android gravity reading, which points away from the ground when the phone is at rest.
         *
         * @param quarterTurns the display rotation, as in `Surface.ROTATION_*`
         */
        fun fromGravity(x: Float, y: Float, z: Float, quarterTurns: Int): Tilt? {
            val length = sqrt(x * x + y * y + z * z)
            if (length < 1f) return null
            val (sx, sy) = when (quarterTurns) {
                1 -> -y to x
                2 -> -x to -y
                3 -> y to -x
                else -> x to y
            }
            val deg = 180 / PI.toFloat()
            return Tilt(
                rollDeg = atan2(sx, sy) * deg,
                pitchDeg = asin((-z / length).coerceIn(-1f, 1f)) * deg,
            )
        }
    }
}
