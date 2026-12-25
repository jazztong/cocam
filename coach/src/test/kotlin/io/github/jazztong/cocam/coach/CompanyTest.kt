package io.github.jazztong.cocam.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanyTest {
    private fun at(left: Float, top: Float, right: Float, bottom: Float, sure: Float = 0.8f) = Someone(Box(left, top, right, bottom), sure)

    /** An adult who bends over a child, both turned away. The child is found twice. */
    private val adultAndChild = listOf(at(0.48f, 0.21f, 1f, 0.99f), at(0.38f, 0.38f, 0.65f, 0.83f), at(0.37f, 0.38f, 0.61f, 0.57f))

    private fun advise(everyone: List<Someone>, faces: List<Face> = emptyList(), shot: Shot = Shot.AUTO) = Coach().let { coach ->
        (0L..8000L step 100).map {
            coach.advise(
                Frame(it, 0.75f, focalOverHeight(23f, 0.75f), 0f, 0f, null, faces, everyone, zoom = 1f, maxZoom = 3f), shot,
            )
        }
    }

    @Test fun `people who turn away are framed together`() {
        assertEquals(2, Company.of(adultAndChild, emptyList()).size)
        val advice = advise(adultAndChild).last()
        assertEquals(Shot.GROUP, advice.shot)
        assertTrue(advice.candid && advice.facesHidden)
        assertEquals(0.38f, advice.subject!!.left, 0.001f)
        assertEquals(1f, advice.subject!!.right, 0.001f)
        assertEquals("the adult is cut off on the right", Move.AIM_RIGHT, advice.instruction.move)
        val box = advice.framing!!
        assertTrue("$box", box.left < 0.38f && box.right > 1f && box.top < 0.21f && box.bottom >= 0.99f)
    }

    @Test fun `a thing that looks a little like a person is left out`() {
        val hand = at(0.74f, 0.01f, 0.9f, 0.36f, sure = 0.4f)
        assertTrue(Company.of(listOf(hand), emptyList()).isEmpty())
        assertEquals(listOf(hand.box), Company.of(listOf(hand), listOf(Face(Box(0.78f, 0.03f, 0.86f, 0.12f), 0f, 1f))))
    }

    @Test fun `once framed they are asked for their faces and then left alone`() {
        val centered = adultAndChild.map { it.copy(box = Box(it.box.left - 0.19f, it.box.top - 0.04f, it.box.right - 0.19f, it.box.bottom - 0.04f)) }
        val moves = advise(centered).map { it.instruction.move }
        assertTrue("$moves", Move.POSE in moves)
        assertEquals(Move.SHOOT, moves.last())
    }

    @Test fun `passers-by do not count`() {
        val main = at(0.18f, 0.25f, 0.85f, 0.99f)
        val behind = at(0.75f, 0.36f, 0.98f, 1f)
        val face = Face(Box(0.4f, 0.28f, 0.6f, 0.45f))
        assertEquals(listOf(main.box), Company.of(listOf(main, behind), listOf(face)))
        assertEquals("two who both look", 2, Company.of(listOf(main, behind), listOf(face, Face(Box(0.82f, 0.38f, 0.9f, 0.46f)))).size)
        assertTrue("a crowd", Company.of(List(5) { at(it * 0.2f, 0.7f, it * 0.2f + 0.05f, 0.9f) }, emptyList()).isEmpty())
        assertEquals("too far apart", 1, Company.of(listOf(at(0f, 0.2f, 0.2f, 0.9f), at(0.8f, 0.2f, 0.98f, 0.9f)), emptyList()).size)
    }

    @Test fun `one small person belongs in the picture`() {
        val advice = advise(listOf(at(0.57f, 0.4f, 0.61f, 0.58f, 0.5f))).last()
        assertEquals(Shot.SCENIC, advice.shot)
        assertFalse(advice.candid)
        assertEquals(Shot.VIEW, advise(listOf(at(0.57f, 0.4f, 0.59f, 0.48f, 0.5f))).last().shot)
    }

    @Test fun `too wide a group means a step back`() =
        assertEquals(Move.STEP_BACK, advise(listOf(at(0f, 0.1f, 0.5f, 0.95f), at(0.5f, 0.1f, 1f, 0.95f))).last().instruction.move)

    @Test fun `an adult beside a child is asked to go down`() {
        val faces = listOf(Face(Box(0.35f, 0.21f, 0.43f, 0.29f)), Face(Box(0.58f, 0.51f, 0.65f, 0.58f)))
        assertTrue(advise(listOf(at(0.3f, 0.2f, 0.5f, 0.9f), at(0.52f, 0.5f, 0.7f, 0.9f)), faces).last().headsApart)
    }
}
