package io.github.jazztong.cocam

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints

/** Turns the content clockwise by a multiple of 90 degrees, and gives it the space it has once turned. */
fun Modifier.turned(degrees: Int) = layout { measurable, outer ->
    val sideways = degrees % 180 != 0
    val inner = if (sideways) Constraints(outer.minHeight, outer.maxHeight, outer.minWidth, outer.maxWidth) else outer
    val content = measurable.measure(inner)
    val width = if (sideways) content.height else content.width
    val height = if (sideways) content.width else content.height
    layout(width, height) {
        content.placeWithLayer((width - content.width) / 2, (height - content.height) / 2) {
            rotationZ = degrees.toFloat()
        }
    }
}
