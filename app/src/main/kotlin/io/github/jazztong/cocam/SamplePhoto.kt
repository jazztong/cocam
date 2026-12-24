package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import androidx.core.graphics.set
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Posture
import io.github.jazztong.cocam.coach.Shot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * What the finished photo would look like: this place in the best framing, with a sample person posing where the real
 * one should be. Places, groups and people who need no pose are only framed. It is drawn on the phone, in a moment.
 *
 * @param picture what the camera sees, without any guide on it
 * @return null when there is nothing to show yet
 */
fun samplePhoto(picture: Bitmap, advice: Advice): Bitmap? {
    advice.withPerson?.let { return samplePhoto(picture, it) }
    if (advice.view == null && advice.target == null) return null
    val growth = LONG_SIDE.toFloat() / max(picture.width, picture.height)
    val width = (picture.width * growth).roundToInt()
    val height = (picture.height * growth).roundToInt()
    val source = picture.copy(Bitmap.Config.ARGB_8888, true)
    val subject = advice.subject
    // Someone who is best left as they are is shown as they are, like a group.
    val asTheyAre = subject != null && advice.pose == null
    val target = advice.target.takeIf { advice.view == null && advice.shot != Shot.GROUP && !asTheyAre }
    if (target != null && subject != null) removePerson(source, subject)

    val photo = createBitmap(width, height)
    val canvas = Canvas(photo)
    // Portrait mode blurs the place behind a person.
    val portrait = target != null && (advice.shot == Shot.HALF_BODY || advice.shot == Shot.CLOSE_UP)
    drawFramed(canvas, if (portrait) blurred(source) else source, advice.framing ?: WHOLE)
    if (target != null) {
        val torso = target.height / Coach.spanInTorsos(advice.shot) * height
        SamplePerson(
            canvas,
            PointF(target.centerX * width, target.top * height + torso * HEAD),
            torso,
            advice.pose?.pose ?: Posture.WEIGHT_ON_ONE_LEG.pose,
            advice.posture,
        ).draw(lightOf(photo))
    }
    return photo
}

/** Fills the canvas with one part of the picture. Whatever is missing beyond its edges is mirrored. */
private fun drawFramed(canvas: Canvas, picture: Bitmap, framing: Box) {
    val size = framing.width.coerceIn(0.3f, 1.25f)
    // Not far beyond the edges, where there would be more mirror than picture.
    fun start(middle: Float) = (middle - size / 2).let { if (size >= 1) (1 - size) / 2 else it.coerceIn(-0.12f, 1.12f - size) }
    val left = if (framing.width == 1f) framing.left.coerceIn(-0.12f, 0.12f) else start(framing.centerX)
    val top = if (framing.width == 1f) framing.top.coerceIn(-0.12f, 0.12f) else start(framing.centerY)
    val matrix = Matrix().apply {
        setTranslate(-left * picture.width, -top * picture.height)
        postScale(canvas.width / (picture.width * size), canvas.height / (picture.height * size))
    }
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    paint.shader = BitmapShader(picture, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply { setLocalMatrix(matrix) }
    canvas.drawPaint(paint)
}

/** Smooths over the real person with what is on both sides of them, so they do not show behind the sample. */
private fun removePerson(picture: Bitmap, person: Box) {
    val columns = 48
    // Few rows, or the edges would be drawn out into stripes.
    val rows = 14
    val small = blurred(picture).scale(columns, rows)
    val margin = person.width * 0.35f
    val left = ((person.left - margin) * columns).roundToInt().coerceIn(0, columns - 2)
    val right = ((person.right + margin) * columns).roundToInt().coerceIn(left + 1, columns - 1)
    val top = ((person.top - margin / 2) * rows).roundToInt().coerceIn(0, rows - 2)
    val patch = small.copy(Bitmap.Config.ARGB_8888, true)
    for (row in top until rows) {
        // At the edge of the picture there is only the person, so the other side has to do.
        val a = small[if (left == 0) right else left, row]
        val b = small[if (right == columns - 1) left else right, row]
        for (column in left..right) {
            patch[column, row] = ColorUtils.blendARGB(a, b, (column - left).toFloat() / (right - left))
        }
    }
    val w = picture.width.toFloat()
    val h = picture.height.toFloat()
    val area = RectF(left * w / columns, top * h / rows, (right + 1) * w / columns, h)
    val canvas = Canvas(picture)
    canvas.saveLayer(area, null)
    canvas.drawBitmap(patch, null, RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
    val soft = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    val clear = Color.TRANSPARENT
    // No soft edge where the person touches the edge of the picture.
    soft.shader = LinearGradient(
        area.left, 0f, area.right, 0f,
        intArrayOf(if (left == 0) Color.BLACK else clear, Color.BLACK, Color.BLACK, if (right == columns - 1) Color.BLACK else clear),
        floatArrayOf(0f, 0.15f, 0.85f, 1f), Shader.TileMode.CLAMP,
    )
    canvas.drawRect(area, soft)
    soft.shader = LinearGradient(
        0f, area.top, 0f, area.top + area.height() * 0.12f,
        if (top == 0) Color.BLACK else clear, Color.BLACK, Shader.TileMode.CLAMP,
    )
    canvas.drawRect(area, soft)
    canvas.restore()
}

/** Shrinking in steps averages the pixels, and growing again smooths them. */
private fun blurred(picture: Bitmap): Bitmap {
    var small = picture
    while (max(small.width, small.height) > 100) {
        small = small.scale(max(1, small.width / 2), max(1, small.height / 2))
    }
    while (small.width * 2 < picture.width) small = small.scale(small.width * 2, small.height * 2)
    return small.scale(picture.width, picture.height)
}

/** The brightness of the place and a hint of its color, for [SamplePerson.draw]. */
private fun lightOf(photo: Bitmap): Int {
    val mean = blurred(photo).scale(1, 1)[0, 0]
    val brightness = (Color.red(mean) * 0.3f + Color.green(mean) * 0.59f + Color.blue(mean) * 0.11f).coerceAtLeast(1f)
    val strength = (0.55f + brightness / 255 * 0.8f).coerceAtMost(1f)
    fun channel(value: Int) = (255 * strength * (0.75f + 0.25f * (value / brightness).coerceIn(0.6f, 1.3f))).roundToInt().coerceIn(0, 255)
    return Color.rgb(channel(Color.red(mean)), channel(Color.green(mean)), channel(Color.blue(mean)))
}

private val WHOLE = Box(0f, 0f, 1f, 1f)
private const val LONG_SIDE = 1440
