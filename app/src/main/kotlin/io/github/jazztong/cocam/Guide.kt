package io.github.jazztong.cocam

import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Brightness
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Director
import io.github.jazztong.cocam.coach.Frame
import io.github.jazztong.cocam.coach.Light
import io.github.jazztong.cocam.coach.PersonFilter
import io.github.jazztong.cocam.coach.Plan
import io.github.jazztong.cocam.coach.Scene
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.Sunset
import io.github.jazztong.cocam.coach.SunsetFinder
import io.github.jazztong.cocam.coach.Tilt
import io.github.jazztong.cocam.coach.focalOverHeight
import kotlin.math.IEEErem
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan

/**
 * Plans the picture and coaches towards it, whichever camera the picture comes from.
 * Feed it from a single thread; the two settings can change from any.
 *
 * @param drawsOnPicture true when the picture is read back with the guide's own lines on it
 */
class Guide(private val lensMm: Float, private val drawsOnPicture: Boolean) {
    @Volatile var shot = Shot.AUTO

    /** How often another pose was asked for. */
    @Volatile var poseTurn = 0

    /** The zoom before the app changed it, and when someone was last seen since. */
    private class Chosen(val zoom: Float) {
        var seenMs: Long? = null
    }

    @Volatile private var chosen: Chosen? = null

    /** Call before changing the zoom for the photographer, or the larger person would make another shot look better. */
    fun keepShotAt(zoom: Float) {
        if (chosen == null) chosen = Chosen(zoom)
    }

    private val director = Director()
    private val sunsets = SunsetFinder()
    private val filter = PersonFilter()
    private val coach = Coach()
    private var plan = Plan()
    private var last: Advice? = null

    /** A plan from outside, with the scene this phone saw when it arrived. */
    private class Outside(val plan: Plan, val sightDeg: Float?) {
        var scene: Scene? = null
    }

    @Volatile private var outside: Outside? = null

    /** Where the camera points and how wide it sees, to find a spot in the picture again after it moved. */
    class Aim(private val yawDeg: Float, private val widthOverFocal: Float) {
        fun direction(x: Float) = yawDeg + Math.toDegrees(atan((x - 0.5) * widthOverFocal)).toFloat()

        /** Null when it is far out of the picture. */
        fun find(directionDeg: Float): Float? {
            val off = (directionDeg - yawDeg).IEEErem(360f)
            if (abs(off) > 60) return null
            return 0.5f + tan(Math.toRadians(off.toDouble())).toFloat() / widthOverFocal
        }
    }

    @Volatile var aim: Aim? = null
        private set

    /**
     * Follows this plan until the camera points at another kind of place.
     *
     * @param from the aim when the picture was taken that the plan is based on
     */
    fun follow(plan: Plan, from: Aim? = null) {
        poseTurn = 0
        outside = Outside(plan, plan.sightX?.let { from?.direction(it) })
    }

    /** @param zoomKnown false when [zoom] is only assumed */
    fun advise(
        found: People, picture: Brightness, sunset: Sunset?, held: Tilt, timeMs: Long, aspect: Float, zoom: Float, maxZoom: Float,
        zoomKnown: Boolean = true,
    ): Advice {
        val people = found.copy(body = filter.check(found.body, found.faces, timeMs, found.everyone))
        people.labels?.let {
            val visible = people.body != null || people.faces.isNotEmpty() || people.everyone.any { p -> p.sure >= 0.5f && p.box.height > 0.3f }
            plan = director.plan(it, picture, visible, if (drawsOnPicture) last?.target else null)
        }
        outside?.let {
            val since = it.scene ?: plan.scene.also { now -> it.scene = now }
            if (since != plan.scene) outside = null
        }
        val focal = focalOverHeight(lensMm, aspect) * zoom
        val now = held.yawDeg?.let { Aim(it, aspect / focal) }
        aim = now
        val frame = Frame(
            timeMs = timeMs,
            aspect = aspect,
            focal = focal,
            rollDeg = held.rollDeg,
            pitchDeg = held.pitchDeg,
            body = people.body,
            faces = people.faces,
            everyone = people.everyone,
            light = people.faces.maxByOrNull { it.box.height }?.let { Light(picture.mean(it.box), picture.mean()) },
            zoom = zoom,
            maxZoom = maxZoom,
            chosenZoom = chosen?.zoom ?: zoom,
            sightX = outside?.sightDeg?.let { now?.find(it) },
            sunset = sunsets.follow(sunset, timeMs),
            zoomKnown = zoomKnown,
            brightness = picture.light(),
        )
        val advice = coach.advise(frame, shot, outside?.plan ?: plan, poseTurn)
        last = advice
        chosen?.let {
            val seen = it.seenMs
            if (advice.subject != null || seen == null) it.seenMs = timeMs
            else if (timeMs - seen > GONE_MS) chosen = null
        }
        return advice
    }

    private companion object {
        const val GONE_MS = 2000L
    }
}
