package io.github.jazztong.cocam

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Someone
import io.github.jazztong.cocam.coach.Stance
import java.io.Closeable
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds out how each of several people sits or stands. The detector of bodies sees only one body in a picture, so each
 * is cut out, a few at a time. Not for the main thread.
 */
class StanceFinder : Closeable {
    private val poses = PoseDetection.getClient(
        PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE).build(),
    )

    private class Seen(val box: Box, val stance: Stance?, val timeMs: Long)

    private var seen = emptyList<Seen>()

    /** @param aspect width divided by height of the picture */
    fun add(people: List<Someone>, aspect: Float, timeMs: Long, color: (Float, Float) -> Int): List<Someone> {
        val large = people.filter { it.box.height >= SMALLEST }
        if (large.size < 2) return people
        val known = large.associateWith { one ->
            seen.filter { timeMs - it.timeMs < FORGET_MS }.maxByOrNull { it.box.overlap(one.box) }?.takeIf { it.box.overlap(one.box) > 0.5f }
        }
        val now = large.sortedBy { known[it]?.timeMs ?: 0L }.take(AT_ONCE)
            .filter { timeMs - (known[it]?.timeMs ?: 0L) > AGAIN_MS }
            .associateWith { Seen(it.box, stanceIn(it.box, aspect, color), timeMs) }
        val all = known + now
        seen = all.values.filterNotNull()
        return people.map { it.copy(stance = all[it]?.stance) }
    }

    private fun stanceIn(person: Box, aspect: Float, color: (Float, Float) -> Int): Stance? {
        val left = max(0f, person.left - person.width * 0.12f)
        val right = min(1f, person.right + person.width * 0.12f)
        val top = max(0f, person.top - person.height * 0.08f)
        val bottom = min(1f, person.bottom + person.height * 0.08f)
        val shape = (right - left) * aspect / (bottom - top)
        // ML Kit wants at least 32 pixels each way.
        val width = (SIDE * min(shape, 1f)).roundToInt().coerceAtLeast(32)
        val height = (SIDE / max(shape, 1f)).roundToInt().coerceAtLeast(32)
        val pixels = IntArray(width * height) {
            val x = left + (it % width + 0.5f) / width * (right - left)
            val y = top + (it / width + 0.5f) / height * (bottom - top)
            color(x, y) or (0xFF shl 24)
        }
        val image = InputImage.fromBitmap(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888), 0)
        val pose = Tasks.await(poses.process(image), 5, TimeUnit.SECONDS)
        return pose.toBody(width.toFloat(), height.toFloat())?.let { Coach.stanceOf(it, width.toFloat() / height) }
    }

    override fun close() = poses.close()

    /** From 0 for apart to 1 for the same. */
    private fun Box.overlap(other: Box): Float {
        val wide = min(right, other.right) - max(left, other.left)
        val high = min(bottom, other.bottom) - max(top, other.top)
        if (wide <= 0 || high <= 0) return 0f
        val common = wide * high
        return common / (width * height + other.width * other.height - common)
    }

    private companion object {
        const val SIDE = 384
        const val SMALLEST = 0.2f
        const val AT_ONCE = 2
        const val AGAIN_MS = 900L
        const val FORGET_MS = 5000L
    }
}
