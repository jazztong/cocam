package io.github.jazztong.cocam.coach

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A person somewhere in the picture, seen from any side.
 *
 * @param sure from 0 to 1
 */
data class Someone(val box: Box, val sure: Float)

/** Works out who of all the people in a picture it is about. */
internal object Company {
    /** The ones who belong together, the main one first. Empty when there are only passers-by. */
    fun of(everyone: List<Someone>, faces: List<Face>): List<Box> {
        val people = withoutDoubles(everyone)
        // Things can look a little like a person. Who the picture is about must be clear.
        val main = people.filter { it.sure >= CLEAR || it.box.height < NEAR || faceOf(it.box, faces) != null }
            .maxByOrNull { it.box.area }?.box ?: return emptyList()
        // Several small people are a crowd that belongs to the place. A single one was put there.
        if (main.height < NEAR) {
            val alone = people.singleOrNull()?.takeIf { it.sure >= 0.45f && main.height >= FAR }
            return listOfNotNull(alone?.box)
        }
        // Behind someone who poses, people without a face are passers-by unless they are about as large.
        val poses = faces.any { abs(it.yawDeg) <= FACING && it.isOf(main) && people.filter { one -> it.isOf(one.box) }.minBy { one -> it.distanceTo(one.box) }.box === main }
        val members = mutableListOf(main)
        val others = people.map { it.box }.filter { box ->
            val share = box.area / main.area
            box !== main && box.height > main.height * 0.4f &&
                share > (if (poses && faces.none { it.isOf(box) && !it.isOf(main) }) 0.45f else 0.2f)
        }.toMutableList()
        while (true) {
            val next = others.firstOrNull { box -> members.any { gap(it, box) < main.width / 2 } } ?: return members
            members += next
            others -= next
        }
    }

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
        box.centerX in person.left..person.right && box.centerY in person.top - person.height * 0.05f..person.top + person.height * 0.4f

    /** From the middle of the face to the top of this person, where the head is. */
    private fun Face.distanceTo(person: Box) = hypot(box.centerX - person.centerX, box.centerY - person.top)

    fun faceOf(person: Box, faces: List<Face>) = faces.firstOrNull { it.isOf(person) }

    private val Box.area get() = width * height

    private const val CLEAR = 0.5f
    private const val NEAR = 0.3f
    private const val FAR = 0.12f
    private const val FACING = 45f
}
