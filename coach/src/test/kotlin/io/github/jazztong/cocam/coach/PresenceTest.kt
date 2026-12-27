package io.github.jazztong.cocam.coach

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceTest {
    private val presence = Presence()

    @Test
    fun `stays when nothing is known`() {
        assertFalse(presence.isAway(0))
        assertFalse(presence.isAway(60_000))
    }

    @Test
    fun `goes at once over its own screens, even with the camera open`() {
        presence.inUse = true
        presence.cameraApp = true
        presence.ownScreen = true
        assertTrue(presence.isAway(0))
        presence.ownScreen = false
        assertFalse(presence.isAway(1))
    }

    @Test
    fun `goes when the camera was closed, but not while it changes the lens`() {
        presence.inUse = true
        assertFalse(presence.isAway(0))
        presence.inUse = false
        assertFalse(presence.isAway(1000))
        presence.inUse = true
        assertFalse(presence.isAway(1500))
        presence.inUse = false
        assertFalse(presence.isAway(2000))
        assertTrue(presence.isAway(3500))
        presence.inUse = true
        assertFalse(presence.isAway(3600))
    }

    @Test
    fun `trusts the app in front when the phone does not tell about its camera`() {
        presence.cameraApp = true
        assertFalse(presence.isAway(0))
        presence.cameraApp = false
        assertFalse(presence.isAway(1000))
        assertTrue(presence.isAway(2500))
        // The camera inside a chat app.
        presence.inUse = true
        assertFalse(presence.isAway(3000))
    }
}
