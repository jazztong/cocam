package io.github.jazztong.cocam

import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Brightness
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Director
import io.github.jazztong.cocam.coach.Frame
import io.github.jazztong.cocam.coach.Light
import io.github.jazztong.cocam.coach.Plan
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
    private val coach = Coach()
    private var plan = Plan()
    private var last: Advice? = null

    fun advise(
        people: People, picture: Brightness, held: Tilt, timeMs: Long, aspect: Float, zoom: Float, maxZoom: Float,
    ): Advice {
        people.labels?.let {
            val visible = people.body != null || people.faces.isNotEmpty()
            plan = director.plan(it, picture, visible, if (drawsOnPicture) last?.target else null)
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
        return coach.advise(frame, shot, plan, poseTurn).also { last = it }
    }
}
