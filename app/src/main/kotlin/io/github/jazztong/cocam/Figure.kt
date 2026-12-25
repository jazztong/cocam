package io.github.jazztong.cocam

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Arrangement
import io.github.jazztong.cocam.coach.Bone
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Limb
import io.github.jazztong.cocam.coach.Placed
import io.github.jazztong.cocam.coach.PoseMatch
import io.github.jazztong.cocam.coach.Pt

/** Crown to shoulders, in torso lengths. */
internal const val HEAD = 0.64f

/** The body to copy, life size, on the spot where the person should be. */
@Composable
fun TargetFigure(advice: Advice, modifier: Modifier = Modifier) {
    val target = advice.target ?: return
    val pose = advice.pose?.takeIf { advice.overlaid } ?: return
    // Fainter once someone is there, so their face stays clear. Faded as a whole, so overlapping limbs do not show through each other.
    Canvas(modifier.graphicsLayer(alpha = if (advice.subject == null) 0.6f else 0.45f)) {
        val torso = target.height / Coach.spanInTorsos(advice.shot) * size.height
        clipRect(bottom = target.bottom * size.height) {
            figure(pose, Offset(target.centerX * size.width, target.top * size.height + torso * HEAD), torso)
        }
    }
}

/** The same body, small and whole. */
@Composable
fun PoseFigure(pose: PoseMatch, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val torso = size.height / 3.6f
        // Legs that reach to one side would leave the picture.
        val across = listOf(pose.pose.left, pose.pose.right)
            .flatMap { listOfNotNull(it.shoulder, it.elbow, it.wrist, it.hip, it.knee, it.ankle) }.map { it.x }
        figure(pose, Offset(center.x - (across.min() + across.max()) / 2 * torso, torso * (HEAD + 0.05f)), torso)
    }
}

/** Several people as they should come together, small and whole. */
@Composable
fun ArrangementFigure(arrangement: Arrangement, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val people = arrangement.people
        fun across(one: Placed) = listOf(one.pose.left, one.pose.right).flatMap { side ->
            listOfNotNull(side.shoulder, side.elbow, side.wrist, side.hip, side.knee, side.ankle).map { one.x + it.x * one.size }
        }
        val left = people.flatMap(::across).min() - EDGES
        val right = people.flatMap(::across).max() + EDGES
        val high = people.maxOf { it.drop + it.size * HEAD }
        val unit = minOf(size.width / (right - left), size.height / high)
        for (one in people) {
            val x = center.x + (one.x - (left + right) / 2) * unit
            val y = (size.height + high * unit) / 2 - one.drop * unit
            figure(PoseMatch(one.pose, emptyMap()), Offset(x, y), one.size * unit)
        }
    }
}

/** Limbs are green when they match, amber when they do not and white when they cannot be judged. */
private fun DrawScope.figure(match: PoseMatch, shoulders: Offset, torso: Float) {
    fun Pt.at() = shoulders + Offset(x * torso, y * torso)

    /** Every part is drawn wider in a dark tone first, which leaves an outline. */
    fun limb(bone: Bone, onLeft: Boolean, width: Float, outline: Boolean) {
        val (from, to) = match.pose.side(onLeft).bone(bone) ?: return
        val color = when {
            outline -> Outline
            else -> when (match.limbs[Limb(bone, onLeft)]) {
                true -> Good
                false -> Adjust
                null -> Color.White
            }
        }
        drawLine(color, from.at(), to.at(), (if (outline) width + EDGE else width) * torso, StrokeCap.Round)
    }

    val hipShift = ((match.pose.left.hip?.x ?: 0f) + (match.pose.right.hip?.x ?: 0f)) / 2
    val trunk = Path().apply {
        val corners = listOf(Pt(-0.27f, 0.05f), Pt(0.27f, 0.05f), Pt(hipShift + 0.15f, 1f), Pt(hipShift - 0.15f, 1f))
        corners.map { it.at() }.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
        close()
    }
    for (outline in listOf(true, false)) {
        val color = if (outline) Outline else Color.White
        val edge = if (outline) EDGE * torso else 0f
        drawLine(color, Pt(0f, -0.2f).at(), Pt(0f, 0f).at(), 0.15f * torso + edge)
        drawPath(trunk, color)
        drawPath(trunk, color, style = Stroke(0.2f * torso + edge, join = StrokeJoin.Round))
        for (onLeft in listOf(true, false)) {
            limb(Bone.THIGH, onLeft, 0.24f, outline)
            limb(Bone.SHIN, onLeft, 0.17f, outline)
        }
        val head = Size(torso * 0.32f + edge, torso * 0.45f + edge)
        drawOval(color, Pt(0f, 0.225f - HEAD).at() - Offset(head.width / 2, head.height / 2), head)
    }
    // Arms can cross the body, so each lies on top with an outline of its own.
    for (onLeft in listOf(true, false)) for (outline in listOf(true, false)) {
        limb(Bone.UPPER_ARM, onLeft, 0.15f, outline)
        limb(Bone.FOREARM, onLeft, 0.125f, outline)
    }
}

private val Outline = Color(0xFF20262C)
private const val EDGE = 0.06f

/** Half of a thick limb with its outline. */
private const val EDGES = 0.15f
