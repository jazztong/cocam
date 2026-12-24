package io.github.jazztong.cocam.coach

import java.util.Locale
import kotlin.math.abs

/** Something with a text on the screen of a camera app. */
data class Control(val text: String, val box: Box, val selected: Boolean = false)

/**
 * The mode and zoom controls of a camera app, found by their texts. The numbers are places in the list of controls.
 *
 * @param mode null when unknown
 * @param elsewhere in a mode that this app does not use, such as video
 */
class Panel(
    val modes: Map<CameraMode, Int>,
    val zooms: Map<Float, Int>,
    val mode: CameraMode?,
    val zoom: Float?,
    val elsewhere: Boolean,
) {
    companion object {
        private val ZOOM = Regex("""(?:zoom\s*)?(\d{1,2}(?:\.\d)?)\s*(x|×|times)?(?:\s*zoom)?""", RegexOption.IGNORE_CASE)

        fun read(controls: List<Control>): Panel {
            val modes = CameraMode.entries.mapNotNull { mode ->
                val named = controls.indices.filter { nameOf(controls[it].text) == mode.name }
                (named.firstOrNull { controls[it].selected } ?: named.firstOrNull())?.let { mode to it }
            }.toMap()
            val mode = modes.entries.firstOrNull { controls[it.value].selected }?.key
            val elsewhere = mode == null && modes.isNotEmpty() && controls.any {
                it.selected && it.text.any(Char::isLetter) && sameRow(it, controls[modes.values.first()])
            }

            val ratios = controls.map { control ->
                ZOOM.matchEntire(control.text.trim())?.let { it.groupValues[1].toFloat() to it.groupValues[2].isNotEmpty() }
            }
            // Only a row with several steps, 1x among them, is surely the zoom.
            val row = controls.indices.filter { ratios[it]?.first == 1f }
                .map { one -> controls.indices.filter { ratios[it] != null && sameRow(controls[it], controls[one]) } }
                .maxByOrNull { row -> row.distinctBy { ratios[it]!!.first }.size }
                ?.takeIf { row -> row.distinctBy { ratios[it]!!.first }.size >= 2 }.orEmpty()
            val current = row.firstOrNull { controls[it].selected }
                // Camera apps write 1x for the zoom in use and leave the x out of the others.
                ?: row.filter { ratios[it]!!.second }.takeIf { it.distinctBy { i -> ratios[i]!!.first }.size == 1 }?.first()
            return Panel(
                modes = modes,
                zooms = row.reversed().associateBy { ratios[it]!!.first },
                mode = mode,
                zoom = current?.let { ratios[it]!!.first },
                elsewhere = elsewhere,
            )
        }

        /** Descriptions for screen readers add to the name, as in "Portrait mode, selected". */
        private fun nameOf(text: String) = text.substringBefore(',').trim().uppercase(Locale.ROOT).removeSuffix(" MODE")

        private fun sameRow(a: Control, b: Control) = abs(a.box.centerY - b.box.centerY) < 0.02f
    }
}

/**
 * Decides what to tap in a camera app to get the settings the coach wants. Taps for each wish at most twice and never
 * undoes what the photographer changes afterwards.
 */
class Operator {
    private class Wish(val mode: CameraMode, val zoom: Float?, val sinceMs: Long) {
        var modeTaps = 0
        var zoomTaps = 0
        var modeDone = false
        var zoomDone = zoom == null
    }

    private var wish: Wish? = null
    private var lastTapMs = Long.MIN_VALUE / 2

    /** True when the camera app does not show what is wanted, so the photographer has to choose it. */
    var stuck = false
        private set

    /** @return the control to tap now, as its place in the list that [panel] was read from */
    fun next(panel: Panel, mode: CameraMode, zoom: Float?, timeMs: Long): Int? {
        val now = wish?.takeIf { it.mode == mode && it.zoom == zoom } ?: Wish(mode, zoom, timeMs).also {
            wish = it
            stuck = false
        }
        // While filming, or in a mode someone chose on purpose, hands off.
        if (panel.elsewhere || timeMs - now.sinceMs < STEADY_MS || timeMs - lastTapMs < SETTLE_MS) return null

        if (panel.mode == mode) now.modeDone = true
        if (!now.modeDone) {
            val at = panel.modes[mode]
            if (at != null && now.modeTaps < MAX_TAPS) {
                now.modeTaps++
                // Without a mark on the current mode there is no telling whether it worked, so once is enough.
                if (panel.mode == null) now.modeDone = true
                lastTapMs = timeMs
                return at
            }
            stuck = true
        }
        if (panel.zoom == now.zoom) now.zoomDone = true
        if (!now.zoomDone) {
            val at = panel.zooms[now.zoom]
            if (at != null && now.zoomTaps < MAX_TAPS) {
                now.zoomTaps++
                if (panel.zoom == null) now.zoomDone = true
                lastTapMs = timeMs
                return at
            }
            stuck = true
        }
        if (now.modeDone && now.zoomDone) stuck = false
        return null
    }

    private companion object {
        const val STEADY_MS = 1500L

        /** Changing the mode swaps the controls, which takes a moment. */
        const val SETTLE_MS = 1500L
        const val MAX_TAPS = 2
    }
}
