package io.github.jazztong.cocam.coach

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

data class Tilt(val rollDeg: Float, val pitchDeg: Float) {
    companion object {
        /**
         * From an Android gravity reading, which points away from the ground when the phone is at rest.
         *
         * @param quarterTurns the display rotation, as in `Surface.ROTATION_*`
         */
        fun fromGravity(x: Float, y: Float, z: Float, quarterTurns: Int): Tilt? {
            val length = sqrt(x * x + y * y + z * z)
            if (length < 1f) return null
            val (sx, sy) = when (quarterTurns) {
                1 -> y to -x
                2 -> -x to -y
                3 -> -y to x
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
