package io.github.jazztong.cocam.coach

import kotlin.math.abs

/**
 * Decides when the small picture of the best shot is out of date: when the guide wants something else, or the camera
 * has moved on to another view. It waits until both hold still, because a fresh one takes a clean look at the scene.
 */
class SampleTiming {
    private class Moment(val wanted: List<Any?>, val look: List<Float>, val timeMs: Long)

    private var drawn: Moment? = null
    private var since: Moment? = null

    /**
     * Ask a few times a second.
     *
     * @param place where the camera shows its picture, when that can change
     * @param look the picture in a few patches of brightness, from 0 to 255
     */
    fun due(advice: Advice, look: List<Float>, timeMs: Long, place: Any? = null): Boolean {
        val now = Moment(
            listOf(place, advice.shot, advice.scene, advice.posture, advice.candid, advice.withPerson?.shot, advice.withPerson?.posture),
            look, timeMs,
        )
        val still = since?.takeIf { it.wanted == now.wanted && differ(it.look, look) < MOVED } ?: now.also { since = it }
        if (timeMs - still.timeMs < SETTLED_MS) return false
        val old = drawn
        if (old != null) {
            // At the best moment nothing should flicker, and the picture is as it should be.
            if (advice.ready && old.wanted == now.wanted) return false
            if (timeMs - old.timeMs < PAUSE_MS) return false
            if (old.wanted == now.wanted && differ(old.look, look) < MOVED) return false
        }
        drawn = now
        return true
    }

    /** The next one is due as soon as the view holds still. */
    fun forget() {
        drawn = null
        since = null
    }

    private companion object {
        const val MOVED = 14f
        const val SETTLED_MS = 800L
        const val PAUSE_MS = 4000L
    }
}

/** How far two pictures are apart, patch by patch. */
internal fun differ(a: List<Float>, b: List<Float>) =
    if (a.size != b.size) Float.MAX_VALUE else a.indices.sumOf { abs(a[it] - b[it]).toDouble() }.toFloat() / a.size
