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
import io.github.jazztong.cocam.coach.Tilt
import io.github.jazztong.cocam.coach.focalOverHeight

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

    private val director = Director()
    private val filter = PersonFilter()
    private val coach = Coach()
    private var plan = Plan()
    private var last: Advice? = null

    /** A plan from outside, with the scene this phone saw when it arrived. */
    private class Outside(val plan: Plan) {
        var scene: Scene? = null
    }

    @Volatile private var outside: Outside? = null

    /** Follows this plan until the camera points at another kind of place. */
    fun follow(plan: Plan) {
        poseTurn = 0
        outside = Outside(plan)
    }

    fun advise(
        found: People, picture: Brightness, held: Tilt, timeMs: Long, aspect: Float, zoom: Float, maxZoom: Float,
    ): Advice {
        val people = found.copy(body = filter.check(found.body, found.faces, timeMs))
        people.labels?.let {
            val visible = people.body != null || people.faces.isNotEmpty()
            plan = director.plan(it, picture, visible, if (drawsOnPicture) last?.target else null)
        }
        outside?.let {
            val since = it.scene ?: plan.scene.also { now -> it.scene = now }
            if (since != plan.scene) outside = null
        }
        val frame = Frame(
            timeMs = timeMs,
            aspect = aspect,
            focal = focalOverHeight(lensMm, aspect) * zoom,
            rollDeg = held.rollDeg,
            pitchDeg = held.pitchDeg,
            body = people.body,
            faces = people.faces,
            light = people.faces.maxByOrNull { it.box.height }?.let { Light(picture.mean(it.box), picture.mean()) },
            zoom = zoom,
            maxZoom = maxZoom,
        )
        return coach.advise(frame, shot, outside?.plan ?: plan, poseTurn).also { last = it }
    }
}
