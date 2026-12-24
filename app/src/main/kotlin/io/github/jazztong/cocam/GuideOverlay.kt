package io.github.jazztong.cocam

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Check
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Move
import io.github.jazztong.cocam.coach.Shot
import kotlin.math.abs
import kotlin.math.min

/**
 * Drawn over the picture: the best framing of the person as a box, or where they should stand (dashed) while nobody
 * is there, and the horizon while the phone is not level.
 *
 * @param figure show the pose to copy where the person should be, and mark where they are, instead of the box
 */
@Composable
fun GuideOverlay(advice: Advice?, rollDeg: Float, modifier: Modifier = Modifier, figure: Boolean = false) {
    if (figure && advice != null) TargetFigure(advice, modifier)
    val boxed = advice?.framing != null && (!figure || advice.view != null || advice.pose == null && advice.shot != Shot.GROUP)
    val box = eased(advice?.box.takeIf { boxed })
    val around = eased(advice?.subject.takeIf { !boxed })
    val roll by animateFloatAsState(rollDeg, label = "roll")
    Canvas(modifier) {
        val target = advice?.target
        if (advice != null && boxed) {
            box?.value?.let { frameBox(it.on(size), if (advice.ready) Good else Adjust, thirds = advice.sunset) }
            aimArrow(advice.sideways ?: advice.instruction.move)
        } else if (target != null) {
            val color = if (advice.ready) Good else Color.White
            when {
                advice.shot == Shot.GROUP -> dashed(groupPath(target.on(size)), color)
                figure && advice.pose != null -> Unit
                else -> dashed(silhouette(target, Coach.spanInTorsos(advice.shot), size), color)
            }
            around?.value?.let { corners(it.on(size), if (advice.ready) Good else Adjust) }
            aimArrow(advice.instruction.move)
        }
        if (advice != null && Check.LEVEL !in advice.passed) level(roll)
    }
}

/** The best framing, null while it is no help: when it is as good as the whole picture, and not all is right yet. */
val Advice.box: Box?
    get() = framing?.takeUnless {
        val whole = it.left < EDGE && it.top < EDGE && it.right > 1 - EDGE && it.bottom > 1 - EDGE
        whole && !ready && !sunset
    }

private const val EDGE = 0.07f

/** Glides to where the box is now, instead of jumping there with every picture that was looked at. */
@Composable
private fun eased(box: Box?): State<Rect>? {
    if (box == null) return null
    val now = Rect(box.left, box.top, box.right, box.bottom)
    val shown = remember { Animatable(now, Rect.VectorConverter) }
    LaunchedEffect(now) { shown.animateTo(now, spring(stiffness = Spring.StiffnessMediumLow)) }
    return shown.asState()
}

private fun Rect.on(size: Size) =
    Rect(left * size.width, top * size.height, right * size.width, bottom * size.height)

private fun Box.on(size: Size) = Rect(left, top, right, bottom).on(size)

private fun DrawScope.dashed(path: Path, color: Color) {
    val line = 2.5.dp.toPx()
    drawPath(path, Color.Black.copy(alpha = 0.35f), style = Stroke(line * 2, join = StrokeJoin.Round))
    val dash = PathEffect.dashPathEffect(floatArrayOf(line * 4, line * 3))
    drawPath(path, color, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash))
}

private fun groupPath(area: Rect) =
    Path().apply { addRoundRect(RoundRect(area.inflate(area.height * 0.3f), CornerRadius(area.height * 0.4f))) }

/** Head and shoulders in average proportions, cut where the shot should be cut. */
private fun silhouette(target: Box, span: Float, size: Size): Path {
    val torso = (target.bottom - target.top) / span * size.height
    val x = target.centerX * size.width
    val top = target.top * size.height
    val bottom = target.bottom * size.height
    val shoulderY = top + torso * HEAD
    val shoulder = torso * 0.46f
    val hip = torso * 0.34f
    val hipY = min(top + torso * (1 + HEAD), bottom)
    return Path().apply {
        addOval(Rect(Offset(x - torso * 0.17f, top), Size(torso * 0.34f, torso * 0.47f)))
        moveTo(x - hip, bottom)
        lineTo(x - hip, hipY)
        lineTo(x - shoulder, shoulderY + torso * 0.12f)
        quadraticTo(x - shoulder, shoulderY, x - torso * 0.14f, shoulderY - torso * 0.07f)
        lineTo(x + torso * 0.14f, shoulderY - torso * 0.07f)
        quadraticTo(x + shoulder, shoulderY, x + shoulder, shoulderY + torso * 0.12f)
        lineTo(x + hip, hipY)
        lineTo(x + hip, bottom)
    }
}

/** @param thirds with lines at thirds, like the grid of a camera, to put something on. Stays on the picture, so there is always a box to see. */
private fun DrawScope.frameBox(framing: Rect, color: Color, thirds: Boolean) {
    val inset = 5.dp.toPx()
    val area = framing.let {
        Rect(
            it.left.coerceIn(inset, size.width - inset), it.top.coerceIn(inset, size.height - inset),
            it.right.coerceIn(inset, size.width - inset), it.bottom.coerceIn(inset, size.height - inset),
        )
    }
    if (area.width < inset || area.height < inset) return
    val line = 3.dp.toPx()
    val radius = CornerRadius(8.dp.toPx())
    drawRoundRect(Color.Black.copy(alpha = 0.35f), area.topLeft, area.size, radius, Stroke(line * 2))
    drawRoundRect(color, area.topLeft, area.size, radius, Stroke(line))
    if (!thirds) return
    val thin = 1.dp.toPx()
    val faint = Color.White.copy(alpha = 0.4f)
    for (third in 1..2) {
        val x = area.left + area.width * third / 3
        val y = area.top + area.height * third / 3
        drawLine(faint, Offset(x, area.top), Offset(x, area.bottom), thin)
        drawLine(faint, Offset(area.left, y), Offset(area.right, y), thin)
    }
}

private fun DrawScope.corners(area: Rect, color: Color) {
    val length = min(area.width, area.height) * 0.2f
    val path = Path().apply {
        moveTo(area.left, area.top + length); lineTo(area.left, area.top); lineTo(area.left + length, area.top)
        moveTo(area.right - length, area.top); lineTo(area.right, area.top); lineTo(area.right, area.top + length)
        moveTo(area.right, area.bottom - length); lineTo(area.right, area.bottom); lineTo(area.right - length, area.bottom)
        moveTo(area.left + length, area.bottom); lineTo(area.left, area.bottom); lineTo(area.left, area.bottom - length)
    }
    drawPath(path, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A line that stays parallel to the ground, against two fixed marks. */
private fun DrawScope.level(rollDeg: Float) {
    // Pointing far off level, for instance straight down, the angle means nothing.
    if (abs(rollDeg) > 45) return
    val reach = size.minDimension * 0.18f
    val line = 2.dp.toPx()
    for (side in listOf(-1, 1)) {
        drawLine(
            Color.White, center + Offset(side * reach * 1.15f, 0f), center + Offset(side * reach * 1.4f, 0f), line,
        )
    }
    rotate(rollDeg) {
        drawLine(Adjust, center - Offset(reach, 0f), center + Offset(reach, 0f), line, StrokeCap.Round)
    }
}

private fun DrawScope.aimArrow(move: Move) {
    val length = size.minDimension * 0.14f
    val inset = length * 0.8f
    val (degrees, at) = when (move) {
        Move.AIM_LEFT -> 180f to Offset(inset, center.y)
        Move.AIM_RIGHT -> 0f to Offset(size.width - inset, center.y)
        Move.AIM_UP -> -90f to Offset(center.x, inset)
        Move.AIM_DOWN -> 90f to Offset(center.x, size.height * 0.72f)
        else -> return
    }
    arrow(at, length, degrees, Adjust, 6.dp.toPx())
}

private fun DrawScope.arrow(at: Offset, length: Float, degrees: Float, color: Color, line: Float) = rotate(degrees, at) {
    val tip = at + Offset(length / 2, 0f)
    val path = Path().apply {
        moveTo(at.x - length / 2, at.y)
        lineTo(tip.x, tip.y)
        moveTo(tip.x - length * 0.35f, tip.y - length * 0.35f)
        lineTo(tip.x, tip.y)
        lineTo(tip.x - length * 0.35f, tip.y + length * 0.35f)
    }
    drawPath(path, color, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
fun MoveIcon(move: Move?, color: Color, modifier: Modifier = Modifier, shot: Shot? = null) {
    Canvas(modifier) {
        val s = size.minDimension
        val line = s * 0.1f
        val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (move) {
            Move.AIM_LEFT -> arrow(center, s * 0.8f, 180f, color, line)
            Move.AIM_RIGHT -> arrow(center, s * 0.8f, 0f, color, line)
            Move.AIM_UP -> arrow(center, s * 0.8f, -90f, color, line)
            Move.AIM_DOWN -> arrow(center, s * 0.8f, 90f, color, line)
            Move.RAISE_PHONE, Move.LOWER_PHONE -> {
                // The person from head to feet, with the phone at the height it should be held at.
                drawCircle(color, s * 0.1f, Offset(s * 0.2f, s * 0.1f))
                drawLine(color, Offset(s * 0.2f, s * 0.32f), Offset(s * 0.2f, s * 0.62f), s * 0.2f, StrokeCap.Round)
                drawLine(color, Offset(s * 0.2f, s * 0.65f), Offset(s * 0.2f, s * 0.95f), s * 0.12f, StrokeCap.Round)
                val y = Coach.lensHeight(shot ?: Shot.HALF_BODY) * s
                val dash = PathEffect.dashPathEffect(floatArrayOf(s * 0.05f, s * 0.05f))
                drawLine(Color.White, Offset(s * 0.36f, y), Offset(s * 0.6f, y), s * 0.03f, pathEffect = dash)
                drawRoundRect(Color.White, Offset(s * 0.62f, y - s * 0.13f), Size(s * 0.13f, s * 0.26f), CornerRadius(s * 0.03f))
                arrow(Offset(s * 0.9f, center.y), s * 0.6f, if (move == Move.RAISE_PHONE) -90f else 90f, color, s * 0.07f)
            }
            // Chevrons point away from the photographer for closer, towards them for back.
            Move.STEP_CLOSER, Move.STEP_BACK -> rotate(if (move == Move.STEP_BACK) 180f else 0f) {
                for (y in listOf(0.45f, 0.75f)) {
                    drawPath(
                        Path().apply {
                            moveTo(s * 0.2f, s * y); lineTo(s * 0.5f, s * (y - 0.27f)); lineTo(s * 0.8f, s * y)
                        },
                        color, style = stroke,
                    )
                }
            }
            Move.ROTATE_CLOCKWISE, Move.ROTATE_COUNTERCLOCKWISE -> {
                val clockwise = move == Move.ROTATE_CLOCKWISE
                val inset = Offset(s * 0.15f, s * 0.15f)
                drawArc(color, if (clockwise) 180f else -90f, 270f, false, inset, Size(s * 0.7f, s * 0.7f), style = stroke)
                val end = Offset(s * 0.5f, s * 0.85f)
                val back = if (clockwise) 1 else -1
                drawPath(
                    Path().apply {
                        moveTo(end.x + back * s * 0.16f, end.y - s * 0.16f)
                        lineTo(end.x, end.y)
                        lineTo(end.x + back * s * 0.16f, end.y + s * 0.13f)
                    },
                    color, style = stroke,
                )
            }
            Move.SHOOT -> drawPath(
                Path().apply { moveTo(s * 0.15f, s * 0.55f); lineTo(s * 0.4f, s * 0.8f); lineTo(s * 0.85f, s * 0.25f) },
                color, style = stroke,
            )
            Move.ZOOM_IN -> {
                drawCircle(color, s * 0.3f, Offset(s * 0.42f, s * 0.42f), style = stroke)
                drawLine(color, Offset(s * 0.65f, s * 0.65f), Offset(s * 0.9f, s * 0.9f), line, StrokeCap.Round)
                drawLine(color, Offset(s * 0.3f, s * 0.42f), Offset(s * 0.54f, s * 0.42f), line * 0.8f, StrokeCap.Round)
                drawLine(color, Offset(s * 0.42f, s * 0.3f), Offset(s * 0.42f, s * 0.54f), line * 0.8f, StrokeCap.Round)
            }
            Move.FIND_PERSON, Move.STAND_HERE, Move.RAISE_ARM, Move.LOWER_ARM, Move.BEND_ELBOW, Move.MOVE_LEG,
            Move.WAIT_FOR_EYES, null -> {
                drawCircle(color, s * 0.17f, Offset(s * 0.5f, s * 0.28f), style = stroke)
                drawArc(color, 180f, 180f, false, Offset(s * 0.15f, s * 0.58f), Size(s * 0.7f, s * 0.7f), style = stroke)
            }
        }
    }
}
