package io.github.jazztong.cocam.coach

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A person somewhere in the picture, seen from any side.
 *
 * @param sure from 0 to 1
 * @param stance null while it is not known
 */
data class Someone(val box: Box, val sure: Float, val stance: Stance? = null)

/** Works out who of all the people in a picture it is about. */
internal object Company {
    /** The ones who belong together, the main one first. Empty when there are only passers-by. */
    fun of(everyone: List<Someone>, faces: List<Face>): List<Someone> {
        val people = withoutDoubles(everyone).map { if (it.stance == null || !isTooShort(it, faces)) it else it.copy(stance = null) }
        // Things can look a little like a person. Who the picture is about must be clear.
        val main = people.filter { it.sure >= CLEAR || it.box.height < NEAR || faceOf(it.box, faces) != null }
            .maxByOrNull { it.box.area } ?: return emptyList()
        // Several small people are a crowd that belongs to the place. A single one was put there.
        if (main.box.height < NEAR) {
            val alone = people.singleOrNull()?.takeIf { it.sure >= 0.45f && main.box.height >= FAR }
            return listOfNotNull(alone)
        }
        // Behind someone who poses, people without a face are passers-by unless they are about as large.
        val poses = faces.any { abs(it.yawDeg) <= FACING && it.isOf(main.box) && people.filter { one -> it.isOf(one.box) }.minBy { one -> it.distanceTo(one.box) }=== main }
        val members = mutableListOf(main)
        val others = people.filter { one ->
            val box = one.box
            val share = box.area / main.box.area
            val hasFace = faces.any { it.isOf(box) && !it.isOf(main.box) }
            one !== main && (box.height > main.box.height * 0.4f && share > (if (poses && !hasFace) 0.45f else 0.2f) ||
                share > 0.06f && isBaby(box, main.box, faces))
        }.toMutableList()
        while (true) {
            // Someone who looks at the camera from a little further away is part of it too.
            val next = others.firstOrNull { one ->
                val far = if (poses && faces.any { it.isOf(one.box) && abs(it.yawDeg) <= FACING }) 1.2f else 0.5f
                members.any { gap(it.box, one.box) < main.box.width * far }
            } ?: return members
            members += next
            others -= next
        }
    }

    /** The legs were only guessed: nobody who stands is that short for the size of their face, except a small child. */
    private fun isTooShort(one: Someone, faces: List<Face>): Boolean {
        val face = faceOf(one.box, faces) ?: return false
        return one.stance?.seated != true && one.box.height < face.box.height * 6.9f
    }

    /** Held by someone: small, in front of them, and with a face of its own as large as a baby's. */
    private fun isBaby(box: Box, holder: Box, faces: List<Face>) =
        box.left > holder.left - box.width / 2 && box.right < holder.right + box.width / 2 &&
            faces.any { it.isOf(box) && it.box.height > box.height * 0.2f }

    /** One person is sometimes found twice, once down to the feet and once to the waist. */
    private fun withoutDoubles(everyone: List<Someone>): List<Someone> {
        val kept = mutableListOf<Someone>()
        for (one in everyone.sortedByDescending { it.box.area }) {
            val double = kept.any {
                val common = Box(
                    max(it.box.left, one.box.left), max(it.box.top, one.box.top),
                    min(it.box.right, one.box.right), min(it.box.bottom, one.box.bottom),
                )
                val inside = common.width > 0 && common.height > 0 && common.area > one.box.area * 0.8f
                // A child in front of an adult is inside as well, but its head is lower and it is slimmer.
                inside && abs(it.box.top - one.box.top) < one.box.height * 0.12f && one.box.width > it.box.width * 0.65f
            }
            if (!double) kept += one
        }
        return kept
    }

    private fun gap(a: Box, b: Box) = max(a.left, b.left) - min(a.right, b.right)

    /** The face is at the upper end of this person. */
    private fun Face.isOf(person: Box) =
        box.centerX in person.left..person.right && box.centerY in person.top - person.height * 0.05f..person.top + person.height * 0.45f

    /** From the middle of the face to the top of this person, where the head is. */
    private fun Face.distanceTo(person: Box) = hypot(box.centerX - person.centerX, box.centerY - person.top)

    fun faceOf(person: Box, faces: List<Face>) = faces.firstOrNull { it.isOf(person) }

    private val Box.area get() = width * height

    private const val CLEAR = 0.5f
    private const val NEAR = 0.3f
    private const val FAR = 0.12f
    private const val FACING = 45f
}
