package io.github.jazztong.cocam.coach

import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How close the picture is to the best one, from 1 to 10, so that the photographer sees every move pay off.
 * It is made of the same checks as the instructions: ten means that nothing is left to correct.
 */
internal class Score {
    private val quality = EnumMap<Check, Float>(Check::class.java)
    private var smooth: Float? = null
    private var shown: Int? = null

    /** @param error how far off, in the unit of the tolerance */
    fun rate(check: Check, error: Float, tolerance: Float, ok: Boolean) {
        quality[check] = if (ok) 1f else (1 - (error / tolerance - 1) / HOPELESS).coerceIn(0f, 0.8f)
    }

    fun rate(check: Check, quality: Float) {
        this.quality[check] = quality
    }

    /** @param ready nothing is left to correct; until then the best scores are out of reach */
    fun read(ready: Boolean): Int {
        val total = quality.entries.sumOf { (check, value) -> (check.weight * value).toDouble() }
        var now = (1 + 9 * total / quality.keys.sumOf { it.weight }).toFloat()
        if (!ready) now = minOf(now, 8f)
        val calm = smooth.let { if (it == null) now else it + (now - it) * 0.3f }
        smooth = calm
        // It takes more than a trembling hand to change the number.
        val number = shown?.takeIf { abs(calm - it) < 0.7f } ?: calm.roundToInt()
        shown = number
        return number
    }

    fun forget() {
        quality.clear()
        smooth = null
        shown = null
    }

    private val Check.weight
        get() = when (this) {
            Check.DISTANCE, Check.AIM -> 3
            Check.HEIGHT, Check.LEVEL, Check.POSE -> 2
            Check.LIGHT -> 1
        }

    private companion object {
        /** This many tolerances past the limit, a check is worth nothing. */
        const val HOPELESS = 3f
    }
}
