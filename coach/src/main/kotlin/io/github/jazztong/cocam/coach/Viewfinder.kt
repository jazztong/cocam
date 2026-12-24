package io.github.jazztong.cocam.coach

import kotlin.math.abs
import kotlin.math.max

/**
 * Finds the live picture inside a screenshot of a camera app.
 *
 * Camera apps show the picture between black bars that hold the buttons. A result must repeat before it
 * is used, so a menu or an animation does not move the guide.
 */
class Viewfinder {
    /** The picture as fractions of the screen, null until found. */
    var area: Box? = null
        private set
    private var candidate: Box? = null
    private var repeats = 0

    /** @param luma brightness of the screen, one byte per pixel, row by row */
    fun update(luma: ByteArray, width: Int, height: Int): Box? {
        val found = find(luma, width, height)
        if (found == null) {
            candidate = null
            return area
        }
        repeats = if (candidate?.isNear(found) == true) repeats + 1 else 1
        candidate = found
        if (area == null || repeats >= REPEATS) area = found
        return area
    }

    private fun Box.isNear(other: Box) =
        abs(left - other.left) < 0.01f && abs(right - other.right) < 0.01f &&
            abs(top - other.top) < 0.01f && abs(bottom - other.bottom) < 0.01f

    private fun find(luma: ByteArray, width: Int, height: Int): Box? {
        fun lit(x: Int, y: Int) = (luma[y * width + x].toInt() and 0xFF) > BLACK

        // Rows first, then the columns of those rows, then rows again now that side bars are excluded.
        var columns = 0 until width
        var rows = longestLit(height, LIT_ROW) { y -> share(columns) { x -> lit(x, y) } } ?: return null
        columns = longestLit(width, LIT_COLUMN) { x -> share(rows) { y -> lit(x, y) } } ?: return null
        rows = longestLit(height, LIT_ROW) { y -> share(columns) { x -> lit(x, y) } } ?: return null

        val w = columns.last - columns.first + 1
        val h = rows.last - rows.first + 1
        val shape = max(w, h).toFloat() / minOf(w, h)
        val fillsScreen = w >= width * 0.97f && h >= height * 0.97f
        if (!fillsScreen && SHAPES.none { abs(shape / it - 1) < 0.05f }) return null
        return Box(
            columns.first.toFloat() / width, rows.first.toFloat() / height,
            (columns.last + 1f) / width, (rows.last + 1f) / height,
        )
    }

    private inline fun share(range: IntRange, lit: (Int) -> Boolean): Float {
        var count = 0
        var total = 0
        for (i in range step SAMPLE) {
            total++
            if (lit(i)) count++
        }
        return count.toFloat() / total
    }

    /** The longest run of lines that are part of the picture, ignoring gaps from dark details. */
    private inline fun longestLit(size: Int, threshold: Float, share: (Int) -> Float): IntRange? {
        var best: IntRange? = null
        var start = -1
        var last = -1
        for (i in 0 until size) {
            if (share(i) < threshold) continue
            if (start < 0 || i - last > size * MAX_GAP) start = i
            last = i
            if (best == null || last - start > best.last - best.first) best = start..last
        }
        return best?.takeIf { it.last - it.first > size * 0.25f }
    }

    private companion object {
        const val BLACK = 10
        const val SAMPLE = 3
        // Buttons and labels on a black bar light up less of a line than this.
        const val LIT_ROW = 0.55f
        // Lower, because someone dressed in black can fill most of the height of the picture.
        const val LIT_COLUMN = 0.25f
        const val MAX_GAP = 0.01f
        const val REPEATS = 4
        val SHAPES = listOf(1f, 4f / 3, 16f / 9)
    }
}
