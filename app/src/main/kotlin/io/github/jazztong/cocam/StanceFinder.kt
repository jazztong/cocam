package io.github.jazztong.cocam

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import io.github.jazztong.cocam.coach.Body
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Someone
import io.github.jazztong.cocam.coach.Stance
import java.io.Closeable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Finds out how each of several people sits or stands, a few at a time. ML Kit sees only one body in a picture and
 * cannot run twice at once, so this runs the BlazePose models themselves on each person.
 * Create, use and close it on one thread.
 */
class StanceFinder(context: Context) : Closeable {
    private val finder = Model(context, "people/pose_detection.tflite", FINDER_SIDE)
    private val marker = Model(context, "people/pose_landmark_lite.tflite", MARKER_SIDE)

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
        // From here on everything is measured in heights of the picture, and only this person is looked at.
        val width = (right - left) * aspect
        val height = bottom - top
        val body = bodyIn(width, height) { x, y ->
            if (x < 0 || y < 0 || x >= width || y >= height) 0 else color(min(left + x / aspect, 0.9999f), min(top + y, 0.9999f))
        }
        return body?.let { Coach.stanceOf(it, width / height) }
    }

    private fun bodyIn(width: Float, height: Float, color: (Float, Float) -> Int): Body? {
        val side = max(width, height)
        val (places, scores) = finder.run(Square(width / 2, height / 2, side), -1f, color)
        val best = scores.indices.maxByOrNull { scores[it] }?.takeIf { scores[it] >= 0f } ?: return null
        val (acrossOf, downOf) = ANCHORS[best]
        fun point(i: Int) = Pair(
            (places[best * 12 + i * 2] / FINDER_SIDE + acrossOf - 0.5f) * side + width / 2,
            (places[best * 12 + i * 2 + 1] / FINDER_SIDE + downOf - 0.5f) * side + height / 2,
        )
        // The middle of the hips, and a point as far above it as the body reaches.
        val (hipX, hipY) = point(2)
        val (endX, endY) = point(3)
        val around = Square(hipX, hipY, 2.5f * hypot(endX - hipX, endY - hipY), atan2(endX - hipX, hipY - endY))
        val (marks, sure) = marker.run(around, 0f, color)
        if (sure[0] <= 0.5f) return null
        return bodyOf(width, height) { i ->
            val (x, y) = around.at(marks[i * 5] / MARKER_SIDE, marks[i * 5 + 1] / MARKER_SIDE)
            Mark(x, y, 1 / (1 + exp(-marks[i * 5 + 3])))
        }
    }

    override fun close() {
        finder.close()
        marker.close()
    }

    /** A part of the picture, turned clockwise by an angle. */
    private class Square(val x: Float, val y: Float, val side: Float, angle: Float = 0f) {
        private val cos = cos(angle)
        private val sin = sin(angle)

        /** @param across from 0 to 1, as [down] is */
        fun at(across: Float, down: Float): Pair<Float, Float> {
            val u = (across - 0.5f) * side
            val v = (down - 0.5f) * side
            return Pair(x + u * cos - v * sin, y + u * sin + v * cos)
        }
    }

    private class Model(context: Context, name: String, private val side: Int) : Closeable {
        private val model = CompiledModel.create(
            context.assets, name,
            CompiledModel.Options(Accelerator.CPU).apply { cpuOptions = CompiledModel.CpuOptions(numThreads = 4) },
        )
        private val inputs = model.createInputBuffers()
        private val outputs = model.createOutputBuffers()
        private val pixels = FloatArray(side * side * 3)

        /** The first two outputs. @param black what the model takes for black, white is 1 */
        fun run(part: Square, black: Float, color: (Float, Float) -> Int): Pair<FloatArray, FloatArray> {
            var at = 0
            for (row in 0 until side) for (column in 0 until side) {
                val (x, y) = part.at((column + 0.5f) / side, (row + 0.5f) / side)
                val rgb = color(x, y)
                for (shift in intArrayOf(16, 8, 0)) pixels[at++] = black + (rgb shr shift and 0xFF) / 255f * (1 - black)
            }
            inputs[0].writeFloat(pixels)
            model.run(inputs, outputs)
            return Pair(outputs[0].readFloat(), outputs[1].readFloat())
        }

        override fun close() {
            (inputs + outputs).forEach { it.close() }
            model.close()
        }
    }

    /** From 0 for apart to 1 for the same. */
    private fun Box.overlap(other: Box): Float {
        val wide = min(right, other.right) - max(left, other.left)
        val high = min(bottom, other.bottom) - max(top, other.top)
        if (wide <= 0 || high <= 0) return 0f
        val common = wide * high
        return common / (width * height + other.width * other.height - common)
    }

    private companion object {
        const val FINDER_SIDE = 224
        const val MARKER_SIDE = 256
        const val SMALLEST = 0.2f
        const val AT_ONCE = 2
        const val AGAIN_MS = 900L
        const val FORGET_MS = 5000L

        /** The places that the finder judges: three grids over the picture, with several guesses for each cell. */
        val ANCHORS = listOf(28 to 2, 14 to 2, 7 to 6).flatMap { (cells, guesses) ->
            (0 until cells * cells * guesses).map {
                val cell = it / guesses
                Pair((cell % cells + 0.5f) / cells, (cell / cells + 0.5f) / cells)
            }
        }
    }
}
