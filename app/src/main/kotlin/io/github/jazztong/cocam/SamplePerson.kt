package io.github.jazztong.cocam

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import io.github.jazztong.cocam.coach.Pose
import io.github.jazztong.cocam.coach.Posture
import io.github.jazztong.cocam.coach.Pt
import io.github.jazztong.cocam.coach.Side
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sign

/**
 * An invented person in the pose to copy, dressed and shaded so that they read as part of a photo.
 *
 * @param shoulders the middle of the shoulders on the canvas
 * @param torso shoulders to hips, in pixels; everything else is measured in it
 */
class SamplePerson(
    private val canvas: Canvas,
    private val shoulders: PointF,
    private val torso: Float,
    private val pose: Pose,
    private val posture: Posture? = null,
) {
    private val hipX = ((pose.left.hip?.x ?: 0f) + (pose.right.hip?.x ?: 0f)) / 2

    /** @param light multiplied with every color, to match the light of the place */
    fun draw(light: Int) {
        groundShadow()
        val tint = Paint().apply { colorFilter = LightingColorFilter(light, 0) }
        canvas.saveLayer(null, tint)
        hairBehind()
        for (side in listOf(pose.left, pose.right)) leg(side)
        neck()
        sweater()
        head()
        for (side in listOf(pose.left, pose.right)) arm(side)
        canvas.restore()
    }

    private fun x(v: Float) = shoulders.x + v * torso
    private fun y(v: Float) = shoulders.y + v * torso

    /** A path in torso lengths. */
    private fun shape(build: Path.() -> Unit) = Path().apply(build).also {
        it.transform(Matrix().apply { setScale(torso, torso); postTranslate(shoulders.x, shoulders.y) })
    }

    /** Lit from the upper left. */
    private fun shaded(color: Int, from: Pt, to: Pt, depth: Float = 0.38f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            x(from.x), y(from.y), x(to.x), y(to.y),
            intArrayOf(ColorUtils.blendARGB(color, Color.WHITE, 0.14f), color, ColorUtils.blendARGB(color, Color.BLACK, depth)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
    }

    private fun flat(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun line(color: Int, width: Float) = flat(color).apply {
        style = Paint.Style.STROKE
        strokeWidth = width * torso
        strokeCap = Paint.Cap.ROUND
    }

    /** A limb that narrows from one joint to the next. */
    private fun taper(a: Pt, b: Pt, ra: Float, rb: Float): Path {
        val length = hypot(b.x - a.x, b.y - a.y).coerceAtLeast(0.001f)
        val nx = -(b.y - a.y) / length
        val ny = (b.x - a.x) / length
        val path = shape {
            moveTo(a.x + nx * ra, a.y + ny * ra)
            lineTo(b.x + nx * rb, b.y + ny * rb)
            lineTo(b.x - nx * rb, b.y - ny * rb)
            lineTo(a.x - nx * ra, a.y - ny * ra)
            close()
        }
        for ((at, r) in listOf(a to ra, b to rb)) {
            path.op(shape { addCircle(at.x, at.y, r, Path.Direction.CW) }, Path.Op.UNION)
        }
        return path
    }

    private fun limb(a: Pt, b: Pt, c: Pt, ra: Float, rb: Float, rc: Float) =
        taper(a, b, ra, rb).apply { op(taper(b, c, rb, rc), Path.Op.UNION) }

    private fun groundShadow() {
        val feet = listOfNotNull(pose.left.ankle, pose.right.ankle)
        if (feet.size < 2) return
        val middle = PointF(x((feet[0].x + feet[1].x) / 2 + 0.08f), y(feet.maxOf { it.y } + 0.11f))
        canvas.save()
        canvas.scale(1f, 0.16f, middle.x, middle.y)
        val radius = 0.62f * torso
        canvas.drawCircle(
            middle.x, middle.y, radius,
            Paint().apply {
                shader = RadialGradient(
                    middle.x, middle.y, radius, intArrayOf(0x90000000.toInt(), 0x50000000, 0),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
                )
            },
        )
        canvas.restore()
    }

    private fun leg(side: Side) {
        val hip = side.hip ?: return
        val knee = side.knee ?: return
        val ankle = side.ankle ?: return
        shoe(ankle, outward = if (ankle.x < hipX) -1 else 1)
        val top = Pt(hip.x * 0.8f + hipX * 0.2f, hip.y)
        val path = limb(top, knee, ankle, 0.165f, 0.115f, 0.085f)
        canvas.drawPath(path, shaded(JEANS, Pt(hip.x - 0.17f, 1f), Pt(hip.x + 0.2f, 1.05f)))
        canvas.drawPath(path, line(0x40000000, 0.008f))
        // Creases at the knee and the hem.
        val crease = line(0x38000000, 0.012f)
        canvas.drawPath(shape { moveTo(knee.x - 0.08f, knee.y - 0.02f); quadTo(knee.x, knee.y + 0.04f, knee.x + 0.07f, knee.y) }, crease)
        canvas.drawPath(shape { moveTo(ankle.x - 0.07f, ankle.y - 0.03f); quadTo(ankle.x, ankle.y + 0.01f, ankle.x + 0.07f, ankle.y - 0.04f) }, crease)
    }

    private fun shoe(ankle: Pt, outward: Int) {
        val toe = ankle.x + outward * 0.05f
        val upper = shape {
            moveTo(ankle.x - 0.075f, ankle.y)
            cubicTo(ankle.x - 0.09f, ankle.y + 0.07f, toe - 0.11f, ankle.y + 0.08f, toe - 0.1f, ankle.y + 0.14f)
            lineTo(toe + 0.1f, ankle.y + 0.14f)
            cubicTo(toe + 0.11f, ankle.y + 0.08f, ankle.x + 0.09f, ankle.y + 0.07f, ankle.x + 0.075f, ankle.y)
            close()
        }
        canvas.drawPath(upper, shaded(SHOE, Pt(toe - 0.1f, ankle.y), Pt(toe + 0.12f, ankle.y + 0.1f), 0.25f))
        canvas.drawPath(shape { moveTo(toe - 0.1f, ankle.y + 0.135f); lineTo(toe + 0.1f, ankle.y + 0.135f) }, line(0xFF9A9A98.toInt(), 0.02f))
    }

    private fun neck() {
        canvas.drawPath(
            shape { addRoundRect(RectF(-0.075f, -0.3f, 0.075f, 0.1f), 0.05f, 0.05f, Path.Direction.CW) },
            shaded(ColorUtils.blendARGB(SKIN, Color.BLACK, 0.14f), Pt(-0.08f, 0f), Pt(0.1f, 0f)),
        )
    }

    private fun sweater() {
        val waist = hipX * 0.6f
        val body = shape {
            moveTo(-0.1f, -0.1f)
            cubicTo(-0.2f, -0.05f, -0.36f, -0.06f, -0.41f, 0.08f)
            cubicTo(-0.4f, 0.2f, -0.33f, 0.25f, -0.315f, 0.36f)
            cubicTo(-0.3f, 0.55f, waist - 0.27f, 0.65f, waist - 0.265f, 0.76f)
            cubicTo(waist - 0.27f, 0.9f, hipX - 0.32f, 1f, hipX - 0.3f, 1.1f)
            quadTo(hipX, 1.16f, hipX + 0.3f, 1.1f)
            cubicTo(hipX + 0.32f, 1f, waist + 0.27f, 0.9f, waist + 0.265f, 0.76f)
            cubicTo(waist + 0.27f, 0.65f, 0.3f, 0.55f, 0.315f, 0.36f)
            cubicTo(0.33f, 0.25f, 0.4f, 0.2f, 0.41f, 0.08f)
            cubicTo(0.36f, -0.06f, 0.2f, -0.05f, 0.1f, -0.1f)
            quadTo(0f, 0.02f, -0.1f, -0.1f)
            close()
        }
        canvas.drawPath(body, knit())
        val fold = line(0x26000000, 0.014f)
        canvas.drawPath(shape { moveTo(waist - 0.24f, 0.8f); quadTo(waist - 0.1f, 0.88f, waist + 0.02f, 0.84f) }, fold)
        canvas.drawPath(shape { moveTo(-0.115f, -0.09f); quadTo(0f, 0.05f, 0.115f, -0.09f) }, line(ColorUtils.blendARGB(SWEATER, Color.BLACK, 0.22f), 0.03f))
        canvas.drawPath(shape { moveTo(hipX - 0.295f, 1.06f); quadTo(hipX, 1.12f, hipX + 0.295f, 1.06f) }, line(0x30000000, 0.012f))
    }

    /** The same light on the body and the arms, so that no seam shows between them. */
    private fun knit() = shaded(SWEATER, Pt(-0.4f, 0.1f), Pt(0.5f, 0.7f))

    /** Elbow and wrist. Where arms reach towards the camera they look shorter or longer than the flat pose has them. */
    private fun reach(side: Side): Pair<Pt, Pt>? {
        val elbow = side.elbow ?: return null
        val wrist = side.wrist ?: return null
        val out = sign(side.shoulder.x)
        return when (posture) {
            Posture.HANDS_IN_POCKETS -> elbow to Pt(hipX + out * 0.29f, 1.03f)
            Posture.ARMS_CROSSED -> Pt(out * 0.41f, 0.56f) to Pt(-out * 0.2f, 0.4f)
            Posture.HAND_TO_CHIN ->
                if (wrist.y < elbow.y - 0.2f) Pt(out * 0.33f, 0.47f) to Pt(out * 0.1f, -0.06f)
                else Pt(out * 0.41f, 0.57f) to Pt(-out * 0.16f, 0.52f)
            else -> elbow to wrist
        }
    }

    private fun arm(side: Side) {
        val (elbow, wrist) = reach(side) ?: return
        val shoulder = Pt(side.shoulder.x * 0.86f, side.shoulder.y + 0.085f)
        val pocket = posture == Posture.HANDS_IN_POCKETS
        if (!pocket) hand(elbow, wrist)
        val sleeve = limb(shoulder, elbow, wrist, 0.12f, 0.09f, 0.066f)
        // The arm lies in front of the body, and a little shadow falls on it.
        canvas.drawPath(sleeve, knit().apply { setShadowLayer(0.03f * torso, 0f, 0.012f * torso, 0x58000000) })
        // Covers the shadow at the shoulder, where the sleeve is part of the body.
        canvas.drawPath(shape { addCircle(shoulder.x * 0.9f, shoulder.y + 0.01f, 0.125f, Path.Direction.CW) }, knit())
        val fold = line(0x2C000000, 0.012f)
        canvas.drawPath(shape { moveTo(elbow.x - 0.06f, elbow.y - 0.03f); quadTo(elbow.x, elbow.y + 0.02f, elbow.x + 0.06f, elbow.y - 0.02f) }, fold)
        if (pocket) {
            canvas.drawPath(shape { moveTo(wrist.x - 0.075f, wrist.y + 0.06f); lineTo(wrist.x + 0.075f, wrist.y + 0.06f) }, line(0x90000000.toInt(), 0.022f))
        }
    }

    private fun hand(elbow: Pt, wrist: Pt) {
        val degrees = Math.toDegrees(atan2(wrist.y - elbow.y, wrist.x - elbow.x).toDouble()).toFloat()
        canvas.save()
        canvas.translate(x(wrist.x), y(wrist.y))
        canvas.rotate(degrees)
        val r = torso * 0.055f
        canvas.drawPath(
            Path().apply {
                addRoundRect(RectF(-r * 0.4f, -r, r * 2f, r), r * 0.8f, r * 0.8f, Path.Direction.CW)
                addRoundRect(RectF(r, -r * 0.86f, r * 3.1f, r * 0.78f), r * 0.7f, r * 0.7f, Path.Direction.CW)
            },
            flat(SKIN),
        )
        val finger = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40602010; strokeWidth = r * 0.12f }
        for (i in -1..1) canvas.drawLine(r * 1.7f, i * r * 0.4f, r * 2.9f, i * r * 0.36f, finger)
        canvas.restore()
    }

    private fun hairBehind() = canvas.drawPath(
        shape {
            moveTo(0f, -0.645f)
            cubicTo(-0.2f, -0.65f, -0.21f, -0.45f, -0.2f, -0.3f)
            cubicTo(-0.2f, -0.17f, -0.17f, -0.1f, -0.1f, -0.09f)
            lineTo(0.1f, -0.09f)
            cubicTo(0.17f, -0.1f, 0.2f, -0.17f, 0.2f, -0.3f)
            cubicTo(0.21f, -0.45f, 0.2f, -0.65f, 0f, -0.645f)
            close()
        },
        flat(ColorUtils.blendARGB(HAIR, Color.BLACK, 0.3f)),
    )

    private fun head() {
        val face = shape {
            moveTo(0f, -0.6f)
            cubicTo(-0.13f, -0.6f, -0.148f, -0.49f, -0.142f, -0.39f)
            cubicTo(-0.136f, -0.29f, -0.06f, -0.215f, 0f, -0.215f)
            cubicTo(0.06f, -0.215f, 0.136f, -0.29f, 0.142f, -0.39f)
            cubicTo(0.148f, -0.49f, 0.13f, -0.6f, 0f, -0.6f)
            close()
        }
        val skin = shaded(SKIN, Pt(-0.13f, -0.5f), Pt(0.17f, -0.3f), 0.2f)
        skin.setShadowLayer(0.04f * torso, 0f, 0.03f * torso, 0x60000000)
        canvas.drawPath(face, skin)
        for (side in listOf(-1, 1)) {
            val at = side * 0.06f
            canvas.drawPath(shape { addOval(RectF(at - 0.026f, -0.427f, at + 0.026f, -0.397f), Path.Direction.CW) }, flat(0xFFF7F3EF.toInt()))
            canvas.drawPath(shape { addCircle(at, -0.412f, 0.0145f, Path.Direction.CW) }, flat(0xFF2B1B14.toInt()))
            canvas.drawPath(shape { moveTo(at - 0.029f, -0.414f); quadTo(at, -0.436f, at + 0.029f, -0.414f) }, line(0xFF2B1B14.toInt(), 0.008f))
            canvas.drawPath(shape { moveTo(at - 0.034f, -0.456f); quadTo(at, -0.474f, at + 0.034f, -0.458f) }, line(HAIR, 0.011f))
            canvas.drawPath(shape { addCircle(side * 0.085f, -0.345f, 0.028f, Path.Direction.CW) }, flat(0x22E05040))
        }
        canvas.drawPath(shape { moveTo(0.012f, -0.39f); quadTo(0.024f, -0.355f, 0f, -0.347f) }, line(0x40803010, 0.007f))
        val smile = shape { moveTo(-0.046f, -0.305f); quadTo(0f, -0.29f, 0.046f, -0.305f); quadTo(0f, -0.245f, -0.046f, -0.305f); close() }
        canvas.drawPath(smile, flat(0xFFFFFFFF.toInt()))
        canvas.drawPath(smile, line(0xFFB4534A.toInt(), 0.009f))
        // Parted hair that frames the face.
        val hair = shape {
            moveTo(0.03f, -0.645f)
            cubicTo(-0.2f, -0.67f, -0.215f, -0.45f, -0.2f, -0.28f)
            cubicTo(-0.2f, -0.2f, -0.17f, -0.14f, -0.145f, -0.13f)
            cubicTo(-0.13f, -0.25f, -0.15f, -0.3f, -0.137f, -0.4f)
            cubicTo(-0.12f, -0.49f, -0.03f, -0.5f, 0.045f, -0.575f)
            cubicTo(0.06f, -0.53f, 0.13f, -0.49f, 0.137f, -0.4f)
            cubicTo(0.15f, -0.3f, 0.13f, -0.25f, 0.145f, -0.13f)
            cubicTo(0.17f, -0.14f, 0.2f, -0.2f, 0.2f, -0.28f)
            cubicTo(0.215f, -0.45f, 0.2f, -0.65f, 0.03f, -0.645f)
            close()
        }
        canvas.drawPath(hair, shaded(HAIR, Pt(-0.2f, -0.6f), Pt(0.2f, -0.3f)))
        canvas.drawPath(shape { moveTo(-0.12f, -0.55f); quadTo(-0.06f, -0.61f, 0f, -0.61f) }, line(0x40FFE0C0, 0.014f))
    }

    private companion object {
        const val SKIN = 0xFFE3AE8C.toInt()
        const val HAIR = 0xFF35231B.toInt()
        const val SWEATER = 0xFFD9694F.toInt()
        const val JEANS = 0xFF3B4C68.toInt()
        const val SHOE = 0xFFF0EEEA.toInt()
    }
}
