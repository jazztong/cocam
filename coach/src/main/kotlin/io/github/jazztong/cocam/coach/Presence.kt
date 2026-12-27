package io.github.jazztong.cocam.coach

/**
 * Decides whether a camera is in front of the user, because over anything else the guide is in the way and warms the
 * phone for nothing. When nothing is known the guide stays, since hiding it over a camera would be worse.
 */
class Presence {
    /** Whether one of Co Cam's own screens is in front. */
    var ownScreen = false

    /** Whether any app has a camera of the phone open. */
    var inUse = false
        set(value) {
            field = value
            // Some phones may not tell, so it only counts as closed after it was seen open.
            if (value) wasUsed = true
        }

    /** Whether the app in front is a camera app, null when that is not known. */
    var cameraApp: Boolean? = null

    private var wasUsed = false
    private var goneMs: Long? = null

    fun isAway(timeMs: Long): Boolean {
        if (ownScreen) return true
        val here = inUse || (cameraApp ?: !wasUsed)
        if (here) {
            goneMs = null
            return false
        }
        // Camera apps close the camera for a moment to change the lens or mode.
        val since = goneMs ?: timeMs.also { goneMs = it }
        return timeMs - since >= GRACE_MS
    }

    private companion object {
        const val GRACE_MS = 1500L
    }
}
