package io.github.jazztong.cocam.coach

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One body in the drawing of an arrangement, in torso lengths of an adult.
 *
 * @param x of the middle of the shoulders
 * @param size 1 for an adult
 * @param lift how far above the ground, for a child on an arm or a lap
 */
data class Placed(val pose: Pose, val x: Float, val size: Float = 1f, val lift: Float = 0f) {
    /** From the shoulders down to the ground. */
    val drop
        get() = lift + size * (0.1f + listOf(pose.left, pose.right).flatMap { listOfNotNull(it.hip, it.knee, it.ankle) }.maxOf { it.y })
}

/** Ways to arrange a couple, a family or friends, from how they are now. The ones at the back are drawn first. */
enum class Arrangement(vararg val people: Placed) {
    /** Two who stand. */
    TURNED_TO_EACH_OTHER(Placed(Bodies.reachRight, -0.5f), Placed(Bodies.reachRight.mirrored(), 0.5f)),
    CLOSE_THE_GAPS(Placed(Bodies.stand, -0.85f), Placed(Bodies.stand.mirrored(), 0.85f), Placed(Bodies.around, 0f)),
    TWO_ROWS(
        Placed(Bodies.stand, -0.95f), Placed(Bodies.around, 0f), Placed(Bodies.stand.mirrored(), 0.95f),
        Placed(Bodies.kneel, -0.6f), Placed(Bodies.kneel.mirrored(), 0.6f),
    ),
    DOWN_TO_THE_CHILD(Placed(Bodies.kneel, -0.85f), Placed(Bodies.kneel.mirrored(), 0.85f), Placed(Bodies.stand, 0f, 0.62f)),
    HAND_IN_HAND(
        Placed(Bodies.walkRight, -1.05f), Placed(Bodies.walkRight.mirrored(), 1.05f), Placed(Bodies.armsUp, 0f, 0.62f),
    ),
    /** Someone carries a child. */
    CHEEK_TO_CHEEK(Placed(Bodies.reachRight, -0.25f), Placed(Bodies.sit, 0.3f, 0.5f, lift = 1.75f)),
    AROUND_THE_CHILD(
        Placed(Bodies.reachRight, -0.6f), Placed(Bodies.reachRight.mirrored(), 0.6f), Placed(Bodies.sit, 0f, 0.5f, lift = 1.75f),
    ),
    /** Some sit, some stand. */
    STAND_BEHIND(Placed(Bodies.around, 0f), Placed(Bodies.sit, -0.65f), Placed(Bodies.sit.mirrored(), 0.65f)),
    ALL_SIT(Placed(Bodies.sit, -1f), Placed(Bodies.sit, 0f), Placed(Bodies.sit.mirrored(), 1f)),
    CHILD_ON_THE_LAP(Placed(Bodies.sit, 0f), Placed(Bodies.sit, 0.35f, 0.55f, lift = 0.95f)),
    /** Also at a table, where no legs show. */
    LEAN_IN(Placed(Bodies.sit, -0.5f), Placed(Bodies.sit.mirrored(), 0.5f)),
    CLOSE_ON_THE_GROUND(Placed(Bodies.low, -0.6f), Placed(Bodies.low.mirrored(), 0.6f)),
}

/** Without comparing anyone with them, so they only need to be clear when small. */
private object Bodies {
    val stand = pose(armL = -12f to 2f, armR = 12f to -4f, legL = -5f to -2f, legR = 5f to 2f)
    /** Both arms around the neighbours. */
    val around = pose(armL = -62f to -40f, armR = 62f to 40f, legL = -5f to -2f, legR = 5f to 2f)
    val reachRight = pose(armL = -12f to 6f, armR = 48f to 78f, legL = -5f to -2f, legR = 8f to 2f)
    val walkRight = pose(armL = -18f to -4f, armR = 32f to 22f, legL = -14f to -8f, legR = 14f to -10f)
    val armsUp = pose(armL = -118f to -128f, armR = 118f to 128f, legL = -12f to -4f, legR = 12f to -8f)
    val kneel = pose(armL = -8f to 40f, armR = 40f to 75f, legL = 6f to -84f, legR = 84f to 0f)
    val sit = Posture.SIT_FORWARD.pose
    val low = Posture.LEGS_TO_THE_SIDE.pose
}

/** Decides how people in one picture should come together. Asks for one thing, and leaves them alone afterwards. */
internal class Arranger {
    private val options = Settled<List<Arrangement>>(emptyList())
    private var chosen: Arrangement? = null
    private var turn = 0
    private var asked = false

    /** @param turn how often another one was asked for; after the last one they stay as they are */
    fun choose(fitting: List<Arrangement>, turn: Int, timeMs: Long): Arrangement? {
        val now = options.follow(fitting, timeMs)
        if (turn != this.turn) asked = false
        this.turn = turn
        // Once they have moved, something else would fit, but nobody wants to be moved around all day.
        if (!asked) chosen = if (now.isEmpty()) null else (now + null)[turn % (now.size + 1)]
        else if (chosen !in now) chosen = null
        return chosen
    }

    fun wasAsked() {
        asked = true
    }

    fun forget() {
        options.forget()
        chosen = null
        turn = 0
        asked = false
    }

    companion object {
        /** @param preferred by a plan from outside, best first */
        fun fitting(people: List<Someone>, scene: Scene, preferred: List<Arrangement> = emptyList()): List<Arrangement> {
            val children = childrenOf(people)
            val carried = people.filter { isCarried(it, people) }
            val grown = people - children.toSet() - carried.toSet()
            val sitting = grown.count { it.stance == Stance.SITTING }
            val low = grown.count { it.stance == Stance.LOW }
            val standing = grown.count { it.stance == Stance.STANDING || it.stance == Stance.LEANING }
            // Where few legs can be seen, as at a table, only the heads can come together.
            val clear = sitting + low + standing >= grown.size / 2f
            val many = standing > 0 && sitting + low == 0
            val outdoors = scene != Scene.INDOOR && scene != Scene.MEAL
            val list = when {
                carried.isNotEmpty() && grown.isNotEmpty() ->
                    if (people.size > 2) listOf(Arrangement.AROUND_THE_CHILD, Arrangement.CHEEK_TO_CHEEK) else listOf(Arrangement.CHEEK_TO_CHEEK)
                !clear -> listOfNotNull(Arrangement.AROUND_THE_CHILD.takeIf { children.isNotEmpty() && people.size > 2 }, Arrangement.LEAN_IN)
                sitting > 0 && standing > 0 -> listOf(Arrangement.STAND_BEHIND, Arrangement.ALL_SIT)
                sitting > 0 && children.isNotEmpty() -> listOf(Arrangement.CHILD_ON_THE_LAP, Arrangement.LEAN_IN)
                standing > 0 && low > 0 -> listOf(Arrangement.TWO_ROWS.takeIf { people.size > 3 } ?: Arrangement.CLOSE_ON_THE_GROUND)
                low > grown.size / 2f && sitting == 0 -> listOf(Arrangement.CLOSE_ON_THE_GROUND, Arrangement.LEAN_IN)
                standing > 0 && children.isNotEmpty() ->
                    listOfNotNull(Arrangement.DOWN_TO_THE_CHILD, Arrangement.HAND_IN_HAND.takeIf { outdoors })
                many && people.size == 2 -> listOf(Arrangement.TURNED_TO_EACH_OTHER, Arrangement.CLOSE_THE_GAPS)
                many && people.size >= 5 -> listOf(Arrangement.TWO_ROWS, Arrangement.CLOSE_THE_GAPS)
                many -> listOf(Arrangement.CLOSE_THE_GAPS)
                else -> listOf(Arrangement.LEAN_IN)
            }
            return list.sortedBy { preferred.indexOf(it).takeIf { at -> at >= 0 } ?: preferred.size }
        }

        /** Whether there are children among grown-ups. */
        fun isFamily(people: List<Someone>): Boolean {
            val small = people.count { isCarried(it, people) } + childrenOf(people).size
            return small > 0 && small < people.size
        }

        /**
         * Those who stand and are still no taller than most of someone grown at the same distance. Only then the feet of
         * both are at the same height in the picture, and someone further away just looks small.
         */
        fun childrenOf(people: List<Someone>): List<Someone> = people.filter { one ->
            one.stance != Stance.SITTING && one.stance != Stance.LOW && !isCarried(one, people) && people.any { other ->
                // Close to the camera the feet are cut off, and only a clear difference counts.
                val cutOff = one.box.bottom > 0.95f && other.box.bottom > 0.95f &&
                    one.box.width < other.box.width * 0.65f && one.box.top > other.box.top + other.box.height * 0.3f
                val near = abs(other.box.bottom - one.box.bottom) < other.box.height * 0.1f && other.box.bottom < 0.98f
                val size = one.box.height / other.box.height
                cutOff || near && when (other.stance) {
                    Stance.STANDING, Stance.LEANING -> size < 0.76f
                    Stance.SITTING -> one.stance != null && size < 1.05f
                    Stance.LOW -> one.stance != null && size < 1.25f
                    null -> size < 0.6f
                }
            }
        }

        /** On an arm, a lap or a back: in front of someone much larger, and well off the ground. */
        fun isCarried(one: Someone, people: List<Someone>) = people.any { other ->
            val a = one.box
            val b = other.box
            val common = min(a.right, b.right) - max(a.left, b.left)
            val inFront = common > a.width * 0.6f
            // Cut off at the waist, a held child reaches as far down as the one who holds it.
            val cutOff = a.bottom > 0.95f && b.bottom > 0.95f && a.width < b.width * 0.65f && a.top > b.top + b.height * 0.15f
            inFront && (cutOff || b.height > a.height * 1.5f &&
                a.bottom < min(b.bottom, 1f) - b.height * 0.25f && a.top > b.top - b.height * 0.2f)
        }
    }
}
