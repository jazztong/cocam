package io.github.jazztong.cocam.coach

/**
 * Tells when a picture that ChatGPT made no longer belongs to what the camera sees. That has to last for a while,
 * because it took long to make and the phone is often lowered while people get ready.
 */
class KeptPicture(private val look: List<Float>, private val timeMs: Long) {
    private var shownMs: Long? = null
    private var awaySinceMs: Long? = null

    /** Ask a few times a second, with [look] as in [SampleTiming.due]. */
    fun outdated(look: List<Float>, nowMs: Long): Boolean {
        val shown = shownMs ?: nowMs.also { shownMs = it }
        if (nowMs - timeMs > LONGEST_MS) return true
        val away = differ(this.look, look) > ANOTHER_PLACE
        val since = if (away) awaySinceMs ?: nowMs else null
        awaySinceMs = since
        return since != null && nowMs - since > AWAY_MS && nowMs - shown > SHOWN_MS
    }

    private companion object {
        /** Stepping closer or a changed exposure stays below it. */
        const val ANOTHER_PLACE = 28f
        const val AWAY_MS = 6_000L
        const val SHOWN_MS = 15_000L
        const val LONGEST_MS = 300_000L
    }
}
