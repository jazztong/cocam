package io.github.jazztong.cocam.coach

import kotlin.math.abs

/**
 * A low sun over dark land or water, where the sky is the best part of the picture.
 *
 * @param horizonY where the land begins
 * @param sunX where the sky is brightest, null when that is not clear
 */
data class Sunset(val horizonY: Float, val sunX: Float?) {
    companion object {
        private const val SIZE = 96
        private const val EDGE = SIZE / 12

        /** @param colorAt the color at a place in the upright picture, as 0xRRGGBB; higher bits are ignored */
        fun find(colorAt: (x: Float, y: Float) -> Int): Sunset? {
            val colors = IntArray(SIZE * SIZE) { colorAt((it % SIZE + 0.5f) / SIZE, (it / SIZE + 0.5f) / SIZE) }
            fun red(x: Int, y: Int) = colors[y * SIZE + x] shr 16 and 0xFF
            fun green(x: Int, y: Int) = colors[y * SIZE + x] shr 8 and 0xFF
            fun blue(x: Int, y: Int) = colors[y * SIZE + x] and 0xFF
            val across = 0 until SIZE

            // The land begins where the picture gets dark all at once.
            val rows = across.map { y -> across.sumOf { green(it, y) }.toFloat() / SIZE }
            fun drop(y: Int) = ((y - EDGE until y).sumOf { rows[it].toDouble() } - (y until y + EDGE).sumOf { rows[it].toDouble() }) / EDGE
            val edge = (EDGE..SIZE - EDGE).maxBy(::drop)
            // Lower down it is the edge of a table rather than of the land.
            if (edge > SIZE * 0.85f) return null
            val contrast = drop(edge) / ((edge - EDGE until edge).sumOf { rows[it].toDouble() } / EDGE)
            if (drop(edge) < if (contrast > 0.5) 35 else 55) return null
            // Late, only the part of the sky around the sun is still bright. A weak edge must go all the way.
            val dark = across.count { x -> (1..EDGE).sumOf { green(x, edge - it) - green(x, edge + it - 1) } > 25 * EDGE }
            if (dark < SIZE * if (contrast > 0.5) 0.58f else if (contrast > 0.45) 0.75f else 0.9f) return null

            // By day the sky above it is blue or white.
            val warmest = (maxOf(0, edge - 3 * EDGE)..edge - EDGE).maxOf { top ->
                (top until top + EDGE).sumOf { y -> across.count { red(it, y) - blue(it, y) > 50 } }
            }
            if (warmest < SIZE * EDGE * 0.4f) return null

            val sky = maxOf(0, edge - 2 * EDGE) until edge
            val glow = across.map { x -> sky.map { red(x, it) + green(x, it) }.sortedDescending().take(3).average() }
            val smooth = across.map { x -> (-3..3).map { glow[(x + it).coerceIn(across)] }.average() }
            val sun = across.maxBy(smooth::get)
            val clear = smooth[sun] - smooth.sorted()[SIZE / 2] > 12
            return Sunset(edge.toFloat() / SIZE, if (clear) (sun + 0.5f) / SIZE else null)
        }
    }
}

/** Follows the sunset from picture to picture, so that one odd reading changes nothing. */
class SunsetFinder {
    private var last: Sunset? = null
    private var hits = 0
    private var seenMs = 0L

    fun follow(found: Sunset?, timeMs: Long): Sunset? {
        if (found == null) {
            if (timeMs - seenMs > LOST_MS) {
                last = null
                hits = 0
            }
        } else {
            seenMs = timeMs
            hits++
            val old = last
            last = if (old == null) found else Sunset(
                blend(old.horizonY, found.horizonY),
                found.sunX?.let { blend(old.sunX ?: it, it) } ?: old.sunX,
            )
        }
        return last?.takeIf { hits >= SURE }
    }

    /** Follows a turn of the phone at once, and calms small jumps. */
    private fun blend(old: Float, new: Float) = if (abs(old - new) > 0.12f) new else old + (new - old) * 0.5f

    private companion object {
        const val LOST_MS = 1000L
        const val SURE = 3
    }
}
