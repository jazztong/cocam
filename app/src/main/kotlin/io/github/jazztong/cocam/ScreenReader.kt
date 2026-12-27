package io.github.jazztong.cocam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Brightness
import io.github.jazztong.cocam.coach.Pace
import io.github.jazztong.cocam.coach.Sunset
import io.github.jazztong.cocam.coach.Viewfinder
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * @param area where the camera app shows its picture, as fractions of the screen
 * @param turn how far to turn that picture clockwise to see it upright, in degrees
 */
data class ScreenAdvice(val advice: Advice, val rollDeg: Float, val area: Box, val turn: Int = 0)

/** Watches another camera app through a small live copy of the screen. */
class ScreenReader(
    context: Context,
    private val projection: MediaProjection,
    private val tilt: TiltSensor,
    lensMm: Float,
    /** Called on a background thread, with null when no camera picture is on the screen. */
    private val onAdvice: (ScreenAdvice?) -> Unit,
) {
    /** The rows of the screen that the guide's card hides, as fractions. */
    @Volatile var covered: ClosedFloatingPointRange<Float>? = null

    /** The part of the screen that the small sample picture hides, as fractions. */
    @Volatile var patch: Box? = null
        set(value) {
            val now = SystemClock.elapsedRealtime()
            // It stays on the screen for a moment after it was moved or taken away.
            field?.takeIf { it != value }?.let { old -> leaving = leaving.filter { it.second > now } + (old to now + LEAVING_MS) }
            field = value
        }

    /** Where the sample picture was until just now, and until when to expect it there. */
    @Volatile private var leaving = emptyList<Pair<Box, Long>>()

    private class Seen(val picture: Bitmap, val turn: Int, val timeMs: Long)

    @Volatile private var lastSeen: Seen? = null

    /** What the camera app showed last, upright. */
    fun picture(): Bitmap? = lastSeen?.run {
        val matrix = Matrix().apply { postRotate(turn.toFloat()) }
        Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, matrix, true)
    }

    /** When that was on the screen, on the clock of [SystemClock.elapsedRealtime]. */
    val seenMs get() = lastSeen?.timeMs ?: 0L

    /** The brightness of what the camera app showed last, to notice another view. */
    fun look(): List<Float>? = lastSeen?.let { lookOf(it.picture) }

    /** Set while something of this app covers the camera's picture. */
    @Volatile var paused = false

    /** Set while no camera is in front. Then the phone does not even copy its screen. */
    fun rest(away: Boolean) = handler.post {
        if (closed || resting == away) return@post
        resting = away
        newest?.close()
        newest = null
        clear = false
        if (away) lastSeen = null
        display?.surface = if (away) null else reader?.surface
        if (!away) pace.wake(SystemClock.elapsedRealtime())
    }

    val guide = Guide(lensMm, drawsOnPicture = true)
    @Volatile var zoom = 1f

    /** Whether [zoom] was read from the camera app or chosen on the card, not just assumed. */
    @Volatile var zoomKnown = false

    /** Whether the camera's picture is on the screen now, with nothing like a menu over it. */
    @Volatile var clear = false
        private set

    /** Set while something of the phone covers the camera, such as its quick settings. */
    @Volatile var hidden = false
    @Volatile var displayRotation = 0

    private val thread = HandlerThread("screen-reader").apply { start() }
    private val handler = Handler(thread.looper)
    private val detector = PersonDetector(context, Executor { handler.post(it) })

    // Everything below is only touched on the thread above.
    private var viewfinder = Viewfinder()
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var detecting = false
    private var closed = false
    private var resting = false
    private var lastMs = 0L
    private var glancedMs = 0L
    private val pace = Pace()
    private val heat = PhoneHeat(context)

    /** The newest screen, kept until the next one, because Android sends none while nothing on it changes. */
    private var newest: Image? = null
    private var newestMs = 0L
    private val next = Runnable(::analyzeNext)
    private var held = 0

    /** Call again whenever the screen changes size, as when the phone is unfolded or turned. */
    fun watch(screenWidth: Int, screenHeight: Int, dpi: Int) = handler.post {
        if (closed) return@post
        val scale = LONG_SIDE.toFloat() / max(screenWidth, screenHeight)
        val width = (screenWidth * scale).roundToInt()
        val height = (screenHeight * scale).roundToInt()
        val old = reader
        if (old != null && old.width == width && old.height == height) return@post
        val next = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        next.setOnImageAvailableListener(::onImage, handler)
        reader = next
        viewfinder = Viewfinder()
        val current = display
        if (current == null) {
            display = projection.createVirtualDisplay(
                "Co Cam", width, height, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, next.surface, null, handler,
            )
        } else {
            // Android allows one virtual display per consent, so it is resized and never recreated.
            current.resize(width, height, dpi)
            current.surface = if (resting) null else next.surface
        }
        newest?.close()
        newest = null
        old?.close()
    }

    fun close() = handler.post {
        closed = true
        handler.removeCallbacks(next)
        newest?.close()
        newest = null
        display?.release()
        reader?.close()
        if (!detecting) finish()
    }

    private fun finish() {
        detector.close()
        thread.quitSafely()
    }

    private fun onImage(source: ImageReader) {
        if (closed || source !== reader) return
        val image = source.acquireLatestImage() ?: return
        newest?.close()
        newest = null
        if (paused || resting) {
            image.close()
            return
        }
        newest = image
        newestMs = SystemClock.elapsedRealtime()
        analyzeNext()
    }

    /** Looks at the newest screen as soon as it may, and again after a while when there is no newer one. */
    private fun analyzeNext() {
        handler.removeCallbacks(next)
        val image = newest ?: return
        if (closed || paused || detecting) return
        val now = SystemClock.elapsedRealtime()
        val wait = glancedMs + GLANCE_MS - now
        if (wait > 0) {
            handler.postDelayed(next, wait)
            return
        }
        glancedMs = now
        pace.ease = heat.read()
        val glance = glanceAt(image)
        if (pace.isDue(glance, now)) {
            pace.looked(glance, now)
            lastMs = now
            analyze(image)
        }
        if (!detecting) handler.postDelayed(next, GLANCE_MS)
    }

    /** Ends the rest between two looks, when something changed that does not show in the picture. */
    fun wake() = handler.post {
        pace.wake(SystemClock.elapsedRealtime())
        analyzeNext()
    }

    private fun glanceAt(image: Image): IntArray {
        val part = viewfinder.area ?: Box(0f, 0f, 1f, 1f)
        val plane = image.planes[0]
        val pixels = plane.buffer
        return Pace.glance { x, y ->
            val row = ((part.top + y * part.height) * image.height).toInt().coerceIn(0, image.height - 1)
            val column = ((part.left + x * part.width) * image.width).toInt().coerceIn(0, image.width - 1)
            pixels.get(row * plane.rowStride + column * plane.pixelStride + 1).toInt() and 0xFF
        }
    }

    private fun analyze(image: Image) {
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val luma = greenOf(plane.buffer, width, height, plane.rowStride, plane.pixelStride)
        if (hidden) {
            clear = false
            onAdvice(null)
            return
        }
        val area = viewfinder.update(luma, width, height, covered)
        clear = viewfinder.steady
        if (area == null) {
            lastSeen = null
            onAdvice(null)
            return
        }
        // Most camera apps never turn their screen, so held sideways their picture lies on its side.
        held = tilt.quarterTurns(held)
        val turn = (displayRotation - held).mod(4) * 90

        val left = (area.left * width).roundToInt()
        val top = (area.top * height).roundToInt()
        val w = (area.width * width).roundToInt().coerceAtMost(width - left)
        val h = (area.height * height).roundToInt().coerceAtMost(height - top)
        val picture = crop(plane, height, left, top, w, h)
        (leaving.filter { newestMs < it.second }.map { it.first } + listOfNotNull(patch)).forEach { cover(picture, it, area) }
        lastSeen = Seen(picture, turn, newestMs)
        val brightness = Brightness.fromLuma(
            ByteBuffer.wrap(luma, top * width + left, luma.size - top * width - left).slice(), w, h, width, 1, turn,
        )
        // Asking a bitmap for one pixel at a time takes far longer, and hundreds of thousands are needed.
        val pixels = IntArray(w * h)
        picture.getPixels(pixels, 0, w, 0, 0, w, h)
        val color = { x: Float, y: Float ->
            val column = when (turn) { 90 -> y; 180 -> 1 - x; 270 -> 1 - y; else -> x } * w
            val row = when (turn) { 90 -> 1 - x; 180 -> 1 - y; 270 -> x; else -> y } * h
            pixels[row.toInt().coerceIn(0, h - 1) * w + column.toInt().coerceIn(0, w - 1)]
        }
        val sunset = Sunset.find(color)
        val tilted = tilt.read(held)
        val aspect = if (turn % 180 == 0) w.toFloat() / h else h.toFloat() / w
        val ratio = zoom
        val known = zoomKnown
        val time = lastMs

        detecting = true
        detector.detect(InputImage.fromBitmap(picture, turn), color, pace.secondaryMs(time)).addOnCompleteListener({ it.run() }) { task ->
            detecting = false
            if (closed) {
                finish()
                return@addOnCompleteListener
            }
            if (task.isSuccessful) {
                val advice = guide.advise(task.result, brightness, sunset, tilted, time, aspect, ratio, MAX_ZOOM, known)
                onAdvice(ScreenAdvice(advice, tilted.rollDeg, area, turn))
            }
            analyzeNext()
        }
    }

    /** Green stands in for brightness: it carries most of it, and black is black in every channel. */
    private fun greenOf(pixels: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int): ByteArray {
        val row = ByteArray(width * pixelStride)
        val out = ByteArray(width * height)
        for (y in 0 until height) {
            pixels.position(y * rowStride)
            pixels.get(row)
            for (x in 0 until width) out[y * width + x] = row[x * pixelStride + 1]
        }
        pixels.rewind()
        return out
    }

    private fun crop(plane: Image.Plane, height: Int, left: Int, top: Int, w: Int, h: Int): Bitmap {
        val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
        // The last row can arrive without its padding.
        val whole = ByteBuffer.allocate(plane.rowStride * height)
        plane.buffer.rewind()
        whole.put(plane.buffer).rewind()
        padded.copyPixelsFromBuffer(whole)
        return Bitmap.createBitmap(padded, left, top, w, h)
    }

    /** Paints over the sample picture with what is beside it, or the person in it would be coached. */
    private fun cover(picture: Bitmap, patch: Box, area: Box) {
        fun x(at: Float) = ((at - area.left) / area.width * picture.width).roundToInt().coerceIn(0, picture.width)
        fun y(at: Float) = ((at - area.top) / area.height * picture.height).roundToInt().coerceIn(0, picture.height)
        val hidden = Rect(x(patch.left), y(patch.top), x(patch.right), y(patch.bottom))
        if (hidden.isEmpty) return
        // The strip on the side where there is more picture left.
        val from = if (hidden.left > picture.width - hidden.right) hidden.left - STRIP else hidden.right
        if (from < 0 || from + STRIP > picture.width) return
        val strip = Bitmap.createBitmap(picture, from, hidden.top, STRIP, hidden.height())
        Canvas(picture).drawBitmap(strip, null, hidden, null)
    }

    private companion object {
        const val STRIP = 3
        const val LEAVING_MS = 1000L
        const val LONG_SIDE = 1200
        const val GLANCE_MS = 100L
        const val MAX_ZOOM = 3f
    }
}
