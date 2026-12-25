package io.github.jazztong.cocam.coach

import java.nio.ByteBuffer
import kotlin.math.abs

/** A coarse brightness map of a camera frame, turned upright. */
class Brightness private constructor(private val cells: IntArray) {

    fun mean(area: Box = Box(0f, 0f, 1f, 1f)): Float {
        var sum = 0
        var count = 0
        for (row in 0 until SIZE) for (col in 0 until SIZE) {
            val x = (col + 0.5f) / SIZE
            val y = (row + 0.5f) / SIZE
            if (x in area.left..area.right && y in area.top..area.bottom) {
                sum += cells[row * SIZE + col]
                count++
            }
        }
        return if (count > 0) sum.toFloat() / count else at(area.centerX, area.centerY)
    }

    /** How much light there is. A bright sky over dark houses counts extra, because that is not the night. */
    fun light(): Float = mean() + 100 * (cells.count { it > 100 }.toFloat() / cells.size - 0.1f).coerceAtLeast(0f)

    /** How busy an area is: the average step in brightness between neighbours, leaving out [except]. */
    fun detail(area: Box, except: Box? = null): Float {
        var sum = 0
        var count = 0
        for (row in 0 until SIZE - 1) for (col in 0 until SIZE - 1) {
            val x = (col + 0.5f) / SIZE
            val y = (row + 0.5f) / SIZE
            if (x !in area.left..area.right || y !in area.top..area.bottom) continue
            if (except != null && x in except.left..except.right && y in except.top..except.bottom) continue
            val here = cells[row * SIZE + col]
            sum += abs(here - cells[row * SIZE + col + 1]) + abs(here - cells[(row + 1) * SIZE + col])
            count += 2
        }
        return if (count > 0) sum.toFloat() / count else 0f
    }

    private fun at(x: Float, y: Float): Float {
        val col = (x * SIZE).toInt().coerceIn(0, SIZE - 1)
        val row = (y * SIZE).toInt().coerceIn(0, SIZE - 1)
        return cells[row * SIZE + col].toFloat()
    }

    companion object {
        private const val SIZE = 48

        /** @param rotationDeg clockwise rotation that makes the buffer upright */
        fun fromLuma(luma: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int, rotationDeg: Int): Brightness {
            val cells = IntArray(SIZE * SIZE)
            for (row in 0 until SIZE) for (col in 0 until SIZE) {
                val x = (col + 0.5f) / SIZE
                val y = (row + 0.5f) / SIZE
                val (bx, by) = when (rotationDeg) {
                    90 -> y to 1 - x
                    180 -> 1 - x to 1 - y
                    270 -> 1 - y to x
                    else -> x to y
                }
                val index = (by * height).toInt() * rowStride + (bx * width).toInt() * pixelStride
                cells[row * SIZE + col] = luma.get(index).toInt() and 0xFF
            }
            return Brightness(cells)
        }
    }
}
