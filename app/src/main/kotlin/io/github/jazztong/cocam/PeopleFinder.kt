package io.github.jazztong.cocam

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Someone
import java.io.Closeable
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Finds everyone in a picture, however they stand and wherever they look, with EfficientDet-Lite2.
 * Create, use and close it on one thread.
 */
class PeopleFinder(context: Context) : Closeable {
    private val model = CompiledModel.create(
        context.assets, "people/efficientdet_lite2_448_ptq.tflite",
        CompiledModel.Options(Accelerator.CPU).apply { cpuOptions = CompiledModel.CpuOptions(numThreads = 4) },
    )
    private val inputs = model.createInputBuffers()
    private val outputs = model.createOutputBuffers()
    private val pixels = ByteArray(SIDE * SIDE * 3)

    /**
     * @param aspect width over height of the upright picture
     * @param color of a place in it, both from 0 to 1
     */
    fun find(aspect: Float, color: (Float, Float) -> Int): List<Someone> {
        // The picture fills the upper left of a square. The rest stays black.
        val width = (SIDE * aspect / max(aspect, 1f)).roundToInt()
        val height = (SIDE / max(aspect, 1f)).roundToInt()
        pixels.fill(0)
        for (y in 0 until height) for (x in 0 until width) {
            val rgb = color((x + 0.5f) / width, (y + 0.5f) / height)
            val at = (y * SIDE + x) * 3
            pixels[at] = (rgb shr 16).toByte()
            pixels[at + 1] = (rgb shr 8).toByte()
            pixels[at + 2] = rgb.toByte()
        }
        inputs[0].writeInt8(pixels)
        model.run(inputs, outputs)
        val (boxes, kinds, scores) = outputs.take(3).map { it.readFloat() }
        val across = SIDE.toFloat() / width
        val down = SIDE.toFloat() / height
        return scores.indices.filter { kinds[it] == PERSON && scores[it] >= LEAST }.map {
            fun edge(i: Int, scale: Float) = (boxes[it * 4 + i] * scale).coerceIn(0f, 1f)
            Someone(Box(edge(1, across), edge(0, down), edge(3, across), edge(2, down)), scores[it])
        }
    }

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
    }

    private companion object {
        const val SIDE = 448
        const val PERSON = 0f
        const val LEAST = 0.35f
    }
}
