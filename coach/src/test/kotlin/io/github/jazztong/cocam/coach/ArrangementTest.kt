package io.github.jazztong.cocam.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrangementTest {
    private fun one(x: Float, top: Float, stance: Stance?, bottom: Float = 0.9f, width: Float = 0.18f) =
        Someone(Box(x - width / 2, top, x + width / 2, bottom), 0.8f, stance)

    private val father = one(0.3f, 0.25f, Stance.STANDING)
    private val mother = one(0.5f, 0.3f, Stance.STANDING)
    private val child = one(0.68f, 0.55f, Stance.STANDING)
    private val grandma = one(0.5f, 0.45f, Stance.SITTING)
    private val baby = one(0.33f, 0.35f, null, bottom = 0.6f, width = 0.1f)

    private fun best(vararg people: Someone, scene: Scene = Scene.GARDEN) = Arranger.fitting(people.toList(), scene).first()

    @Test fun `each family gets what suits how they are`() {
        assertEquals(Arrangement.DOWN_TO_THE_CHILD, best(father, mother, child))
        assertEquals(Arrangement.CHEEK_TO_CHEEK, best(father, baby))
        assertEquals(Arrangement.AROUND_THE_CHILD, best(father, mother, baby))
        assertEquals(Arrangement.STAND_BEHIND, best(father, grandma))
        assertEquals(Arrangement.CHILD_ON_THE_LAP, best(grandma, one(0.7f, 0.52f, Stance.STANDING)))
        assertEquals(Arrangement.LEAN_IN, best(grandma, one(0.7f, 0.44f, Stance.SITTING)))
        assertEquals(Arrangement.CLOSE_ON_THE_GROUND, best(one(0.3f, 0.6f, Stance.LOW), one(0.6f, 0.62f, Stance.LOW)))
        assertEquals(Arrangement.TURNED_TO_EACH_OTHER, best(father, mother))
        assertEquals(Arrangement.CLOSE_THE_GAPS, best(father, mother, one(0.7f, 0.28f, Stance.STANDING)))
        assertEquals(Arrangement.TWO_ROWS, best(*Array(6) { one(0.1f + it * 0.15f, 0.4f, Stance.STANDING) }))
        assertEquals("legs hidden by a table", Arrangement.LEAN_IN, best(one(0.3f, 0.3f, null), one(0.6f, 0.3f, null)))
    }

    @Test fun `children are told from people further away`() {
        assertEquals(listOf(child), Arranger.childrenOf(listOf(father, mother, child)))
        assertTrue(Arranger.isFamily(listOf(father, mother, child)))
        assertFalse(Arranger.isFamily(listOf(father, mother)))
        assertFalse("behind", Arranger.isFamily(listOf(father, one(0.6f, 0.4f, Stance.STANDING, bottom = 0.75f))))
        assertTrue(Arranger.isCarried(baby, listOf(father, baby)))
    }

    @Test fun `a plan from outside changes the order only`() {
        val fitting = Arranger.fitting(listOf(father, mother, child), Scene.GARDEN, listOf(Arrangement.HAND_IN_HAND, Arrangement.TWO_ROWS))
        assertEquals(listOf(Arrangement.HAND_IN_HAND, Arrangement.DOWN_TO_THE_CHILD), fitting)
    }

    private fun faces(people: List<Someone>) = people.map { Face(Box(it.box.centerX - 0.04f, it.box.top + 0.01f, it.box.centerX + 0.04f, it.box.top + 0.07f)) }

    /** Everything else is right, so that only the arrangement is left to ask for. */
    private fun run(coach: Coach, times: LongProgression, people: List<Someone>, turn: Int = 0) = times.map { time ->
        val frame = Frame(time, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, null, faces(people), people, zoom = 1f, maxZoom = 1f)
        coach.advise(frame, poseTurn = turn)
    }

    @Test fun `asks once, and is content with what they do then`() {
        val coach = Coach()
        val people = listOf(father, mother, child)
        val first = run(coach, 0L..8000L step 100, people)
        assertEquals(Shot.GROUP, first.last().shot)
        assertTrue(first.last().family)
        assertTrue("${first.map { it.instruction.move }.distinct()}", first.any { it.instruction.move == Move.POSE && it.arrangement == Arrangement.DOWN_TO_THE_CHILD })
        assertEquals(Move.SHOOT, first.last().instruction.move)

        val down = listOf(one(0.3f, 0.5f, Stance.LOW), one(0.5f, 0.5f, Stance.LOW), child)
        val after = run(coach, 8100L..16000L step 100, down)
        assertTrue(after.none { it.instruction.move == Move.POSE })
        assertNull(after.last().arrangement)

        val next = run(coach, 16100L..20000L step 100, people, turn = 1)
        assertEquals(Arrangement.HAND_IN_HAND, next.last().arrangement)
    }

    @Test fun `knees guessed at the edge of the picture are no seat`() {
        val body = Body(Pt(0.48f, 0.27f), Pt(0.48f, 0.43f), 0.3f, hip = Pt(0.4f, 0.84f), knees = Pt(0.42f, 0.925f))
        assertNull(Coach.stanceOf(body, 0.75f))
        val higher = body.copy(eye = Pt(0.48f, 0.12f), shoulder = Pt(0.48f, 0.28f), hip = Pt(0.4f, 0.69f), knees = Pt(0.42f, 0.775f))
        assertEquals("behind a table", Stance.SITTING, Coach.stanceOf(higher, 0.75f))
    }

    @Test fun `the drawings stand on the ground`() {
        for (arrangement in Arrangement.entries) for (one in arrangement.people) {
            assertTrue("$arrangement", one.drop > 0.8f && one.drop < 3.2f)
        }
    }
}
