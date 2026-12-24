package io.github.jazztong.cocam.coach

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the live picture inside a screenshot of a camera app.
 *
 * Camera apps show the picture between black bars that hold the buttons. Dark things in the picture light up
 * sooner or later as the phone moves, while the bars stay black, so what was lit lately counts as lit. A result
 * must last before it replaces another, so a menu or an animation does not move the guide.
 */
class Viewfinder {
    /** The picture as fractions of the screen, null until found or when it is gone. */
    var area: Box? = null
        private set
    private var candidate: Box? = null
    private var repeats = 0
    private var misses = 0

    /** False while the screen shows something else than usual, such as a menu that was pulled over the camera. */
    var steady = false
        private set

    /** The area before this one, and how often that shows again since. */
    private var before: Box? = null
    private var returns = 0

    /** For each pixel, for how many more screens it counts as lit. */
    private var glow = ByteArray(0)

    /**
     * @param luma brightness of the screen, one byte per pixel, row by row
     * @param covered the rows, as fractions of the screen, that something of ours hides
     */
    fun update(
        luma: ByteArray, width: Int, height: Int, covered: ClosedFloatingPointRange<Float>? = null,
    ): Box? {
        if (glow.size != luma.size) glow = ByteArray(luma.size)
        for (i in luma.indices) {
            if (luma[i].toInt() and 0xFF > BLACK) glow[i] = MEMORY else if (glow[i] > 0) glow[i]--
        }
        val hidden = covered?.let { (it.start * height).toInt()..(it.endInclusive * height).toInt() } ?: IntRange.EMPTY
        val found = find(width, height, hidden)
        if (found == null) {
            candidate = null
            steady = false
            if (++misses >= GONE) area = null
            return area
        }
        misses = 0
        repeats = if (candidate?.isNear(found) == true) repeats + 1 else 1
        candidate = found
        val now = area
        if (now == null) {
            area = found
        } else if (!now.isNear(found) && repeats >= if (found.holds(now)) LONGER_REPEATS else REPEATS) {
            before = now.takeIf { found.holds(it) }
            returns = 0
            area = found
        } else {
            comeBack(luma, width, height, hidden)
        }
        steady = area?.isNear(found) == true
        return area
    }

    /** After a menu over the whole screen is gone, the bars are black at once. No need to wait for all to settle. */
    private fun comeBack(luma: ByteArray, width: Int, height: Int, hidden: IntRange) {
        val old = before ?: return
        val now = area ?: return
        val inside = (old.top * height).toInt() - 1..(old.bottom * height).toInt() + 1
        val rows = ((now.top * height).toInt() until (now.bottom * height).toInt()).filter { it !in inside && it !in hidden }
        val black = rows.count { y -> share(0 until width) { x -> luma[y * width + x].toInt() and 0xFF > BLACK } < LIT_ROW }
        returns = if (rows.isNotEmpty() && black > rows.size * 0.9f) returns + 1 else 0
        if (returns < 3) return
        for (i in glow.indices) if (luma[i].toInt() and 0xFF <= BLACK) glow[i] = 0
        area = old
        candidate = null
        before = null
    }

    private fun Box.holds(other: Box) =
        left < other.left + 0.01f && right > other.right - 0.01f && top < other.top + 0.01f && bottom > other.bottom - 0.01f

    private fun Box.isNear(other: Box) =
        abs(left - other.left) < 0.01f && abs(right - other.right) < 0.01f &&
            abs(top - other.top) < 0.01f && abs(bottom - other.bottom) < 0.01f

    private fun find(width: Int, height: Int, hidden: IntRange): Box? {
        fun lit(x: Int, y: Int) = glow[y * width + x] > 0

        // Rows first, then the columns of those rows, then rows again now that side bars are excluded.
        var columns = 0 until width
        var rows = longestLit(height, LIT_ROW, hidden) { y -> share(columns) { x -> lit(x, y) } } ?: return null
        columns = longestLit(width, LIT_COLUMN) { x -> share(rows, hidden) { y -> lit(x, y) } } ?: return null
        rows = longestLit(height, LIT_ROW, hidden) { y -> share(columns) { x -> lit(x, y) } } ?: return null

        val w = columns.last - columns.first + 1
        var top = rows.first
        var bottom = rows.last + 1
        if (w >= width * 0.97f && bottom - top >= height * 0.97f) return Box(0f, 0f, 1f, 1f)

        // An edge under the cover is worked out from the shapes that cameras use.
        val slack = (height * 0.02f).toInt()
        val near = hidden.first - slack..hidden.last + slack
        if (!hidden.isEmpty() && top in near) {
            top = SHAPES.map { bottom - (w * it).roundToInt() }.filter { it in near }.minByOrNull { abs(it - hidden.first) } ?: top
        } else if (!hidden.isEmpty() && bottom in near) {
            bottom = SHAPES.map { top + (w * it).roundToInt() }.filter { it in near }.minByOrNull { abs(it - hidden.last) } ?: bottom
        }
        val shape = (bottom - top).toFloat() / w
        if (SHAPES.none { abs(shape / it - 1) < 0.05f }) return null
        return Box(
            columns.first.toFloat() / width, max(top, 0).toFloat() / height,
            (columns.last + 1f) / width, min(bottom, height).toFloat() / height,
        )
    }

    private inline fun share(range: IntRange, skip: IntRange = IntRange.EMPTY, lit: (Int) -> Boolean): Float {
        var count = 0
        var total = 0
        for (i in range step SAMPLE) {
            if (i in skip) continue
            total++
            if (lit(i)) count++
        }
        return if (total > 0) count.toFloat() / total else 0f
    }

    /**
     * The longest run of lines that are part of the picture, ignoring gaps from dark details and [skip].
     * Black clothes leave a wider gap, with a good piece of picture on both sides, which bars and buttons never have.
     */
    private inline fun longestLit(
        size: Int, threshold: Float, skip: IntRange = IntRange.EMPTY, share: (Int) -> Float,
    ): IntRange? {
        val runs = mutableListOf<IntRange>()
        var start = -1
        var last = -1
        for (i in 0 until size) {
            if (i in skip) {
                // Only carries on a run that reached it.
                if (start >= 0 && i - last <= size * MAX_GAP) last = i
                continue
            }
            if (share(i) < threshold) continue
            if (start < 0 || i - last > size * MAX_GAP) {
                start = i
                runs += i..i
            }
            last = i
            runs[runs.lastIndex] = start..last
        }
        val best = runs.filter { it.last - it.first > size * PIECE }.fold(emptyList<IntRange>()) { joined, run ->
            val before = joined.lastOrNull()
            if (before != null && run.first - before.last < size * DARK_GAP) joined.dropLast(1) + listOf(before.first..run.last)
            else joined + listOf(run)
        }.maxByOrNull { it.last - it.first }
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
        const val PIECE = 0.05f
        const val DARK_GAP = 0.2f
        const val MEMORY: Byte = 15
        // Longer than the memory, so that something seen once never lasts long enough.
        const val REPEATS = 20
        const val GONE = 40
        // Menus fill more of the screen than the picture did, so that has to last.
        const val LONGER_REPEATS = 45
        /** Height over width: the usual ones upright, square, and the same on their side. */
        val SHAPES = listOf(16f / 9, 4f / 3, 1f, 3f / 4, 9f / 16)
    }
}
