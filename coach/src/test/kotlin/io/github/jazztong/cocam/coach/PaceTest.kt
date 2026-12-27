package io.github.jazztong.cocam.coach

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class PaceTest {
    /** Soft shapes, moved sideways by a part of the picture. */
    private fun view(shift: Float) = Pace.glance { x, y -> (128 + 90 * sin((x + shift) * 14) * sin(y * 9)).toInt() }

    /** @return when it looked, with a new picture 20 times a second */
    private fun looks(pace: Pace, times: LongProgression, shift: (Long) -> Float) = times.filter { time ->
        val glance = view(shift(time))
        pace.isDue(glance, time).also { if (it) pace.looked(glance, time) }
    }

    @Test fun `looks seldom at the same view, even when hands shake`() {
        val looks = looks(Pace(), 0L..30_000L step 50) { 0.004f * sin(it / 250f) }
        assertEquals(12, looks.count { it < 2500 }, 2)
        assertTrue("${looks.count { it >= 15_000 }} looks", looks.count { it >= 15_000 } <= 17)
    }

    @Test fun `follows a moving view at once`() {
        val pace = Pace()
        looks(pace, 0L..20_000L step 50) { 0f }
        val after = looks(pace, 20_050L..22_000L step 50) { (it - 20_000) / 4000f }
        assertTrue("first at ${after.first()}", after.first() < 20_800)
        assertTrue("$after", after.size >= 7)
    }

    @Test fun `does less on a warm phone`() {
        fun count(ease: Float) = looks(Pace().apply { this.ease = ease }, 0L..20_000L step 50) { it / 2000f }.size
        assertTrue("${count(1f)} and ${count(2.5f)}", count(2.5f) < count(1f) * 0.5f)
    }

    private fun assertEquals(wanted: Int, now: Int, off: Int) = assertTrue("$now, not $wanted", now in wanted - off..wanted + off)
}
