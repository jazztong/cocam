package io.github.jazztong.cocam.coach

import kotlin.math.abs

/**
 * Decides how often to look at the picture, because every look warms the phone. Often while the view changes, seldom
 * while it stays the same, and still less when the phone is already warm.
 */
class Pace {
    private var seen: IntArray? = null
    private var seenMs = 0L
    private var movedMs = 0L

    /** 1 while the phone is cool. Above that, everything takes that many times longer. */
    var ease = 1f

    /** How long to wait after a look when nothing in the picture changes. */
    fun restMs(timeMs: Long): Long {
        val still = timeMs - movedMs
        return ((if (still < SETTLED_MS) QUICK_MS else if (still < CALM_MS) SLOW_MS else SLOWEST_MS) * ease).toLong()
    }

    /** How old the answers may get that take the most work and change slowly, such as who else is there. */
    fun secondaryMs(timeMs: Long): Long = maxOf((800 * ease).toLong(), restMs(timeMs) * 3)

    /** @param glance from [glance], of the picture as it is now */
    fun isDue(glance: IntArray, timeMs: Long): Boolean {
        val old = seen
        if (old == null || timeMs - seenMs >= restMs(timeMs)) return true
        // Another view does not have to wait for the rest to end.
        return timeMs - seenMs >= QUICK_MS * ease && differs(old, glance)
    }

    /** Something else is wanted now, so the rest is over. */
    fun wake(timeMs: Long) {
        seen = null
        movedMs = timeMs
    }

    /** Call when the picture is looked at. */
    fun looked(glance: IntArray, timeMs: Long) {
        if (seen.let { it == null || differs(it, glance) }) movedMs = timeMs
        seen = glance
        seenMs = timeMs
    }

    /** Hands are never quite still, so small shifts do not count. */
    private fun differs(a: IntArray, b: IntArray) = a.indices.count { abs(a[it] - b[it]) > STEP } > a.size * PART

    companion object {
        private const val QUICK_MS = 200L
        private const val SLOW_MS = 450L
        private const val SLOWEST_MS = 900L
        private const val SETTLED_MS = 2500L
        private const val CALM_MS = 10_000L
        private const val STEP = 16
        private const val PART = 0.25f
        private const val ACROSS = 12
        private const val DOWN = 16
        private const val POINTS = 6

        /** A few patches of brightness, which take next to nothing to read. @param brightness at a place, from 0 to 255 */
        fun glance(brightness: (x: Float, y: Float) -> Int) = IntArray(ACROSS * DOWN) { cell ->
            var sum = 0
            for (i in 0 until POINTS * POINTS) {
                val x = (cell % ACROSS * POINTS + i % POINTS + 0.5f) / (ACROSS * POINTS)
                val y = (cell / ACROSS * POINTS + i / POINTS + 0.5f) / (DOWN * POINTS)
                sum += brightness(x, y)
            }
            sum / (POINTS * POINTS)
        }
    }
}
