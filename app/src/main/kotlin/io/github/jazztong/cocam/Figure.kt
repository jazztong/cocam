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
import io.github.jazztong.cocam.coach.Bone
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Limb
import io.github.jazztong.cocam.coach.PoseMatch
import io.github.jazztong.cocam.coach.Pt

/** Crown to shoulders, in torso lengths. */
internal const val HEAD = 0.64f

/** The body to copy, life size, on the spot where the person should be. */
@Composable
fun TargetFigure(advice: Advice, modifier: Modifier = Modifier) {
    val target = advice.target ?: return
    val pose = advice.pose ?: return
    // Faded as a whole, so overlapping limbs do not show through each other.
    Canvas(modifier.graphicsLayer(alpha = 0.6f)) {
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
        figure(pose, Offset(center.x, torso * (HEAD + 0.05f)), torso)
    }
}

/** Limbs are green when they match, amber when they do not and white when they cannot be judged. */
private fun DrawScope.figure(match: PoseMatch, shoulders: Offset, torso: Float) {
    fun Pt.at() = shoulders + Offset(x * torso, y * torso)
    val left = match.pose.left
    val right = match.pose.right
    val trunk = Path().apply {
        val start = left.shoulder.at()
        moveTo(start.x, start.y)
        for (corner in listOfNotNull(right.shoulder, right.hip, left.hip).map { it.at() }) lineTo(corner.x, corner.y)
        close()
    }

    fun draw(grow: Float, tint: Color?) {
        fun limb(bone: Bone, onLeft: Boolean, width: Float) {
            val (from, to) = match.pose.side(onLeft).bone(bone) ?: return
            val color = when (match.limbs[Limb(bone, onLeft)]) {
                true -> Good
                false -> Adjust
                null -> Color.White
            }
            drawLine(tint ?: color, from.at(), to.at(), width * torso + grow, StrokeCap.Round)
        }
        val body = tint ?: Color.White
        val head = Size(torso * 0.34f + grow, torso * 0.45f + grow)
        drawOval(body, shoulders + Offset(-head.width / 2, -torso * (HEAD - 0.225f) - head.height / 2), head)
        drawPath(trunk, body)
        drawPath(trunk, body, style = Stroke(torso * 0.16f + grow, join = StrokeJoin.Round))
        for (onLeft in listOf(true, false)) {
            limb(Bone.THIGH, onLeft, 0.22f)
            limb(Bone.SHIN, onLeft, 0.17f)
        }
        // Arms last, because they can cross the body.
        for (onLeft in listOf(true, false)) {
            limb(Bone.UPPER_ARM, onLeft, 0.15f)
            limb(Bone.FOREARM, onLeft, 0.13f)
        }
    }
    draw(torso * 0.07f, Color(0xFF20262C))
    draw(0f, null)
}
