package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import com.google.mlkit.vision.common.InputImage
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Brightness
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Frame
import io.github.jazztong.cocam.coach.Light
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.Viewfinder
import io.github.jazztong.cocam.coach.focalOverHeight
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.roundToInt

/** @param area where the camera app shows its picture, as fractions of the screen */
data class ScreenAdvice(val advice: Advice, val rollDeg: Float, val area: Box)

/** Watches another camera app through a small live copy of the screen. */
class ScreenReader(
    private val projection: MediaProjection,
    private val tilt: TiltSensor,
    private val lensMm: Float,
    /** Called on a background thread. */
    private val onAdvice: (ScreenAdvice) -> Unit,
) {
    @Volatile var shot = Shot.AUTO
    @Volatile var zoom = 1f
    @Volatile var displayRotation = 0

    private val thread = HandlerThread("screen-reader").apply { start() }
    private val handler = Handler(thread.looper)
    private val detector = PersonDetector(Executor { handler.post(it) })
    private val coach = Coach()

    // Everything below is only touched on the thread above.
    private var viewfinder = Viewfinder()
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var detecting = false
    private var closed = false
    private var lastMs = 0L

    /** Call again whenever the screen changes size, as when the phone is unfolded or turned. */
    fun watch(screenWidth: Int, screenHeight: Int, dpi: Int) = handler.post {
        if (closed) return@post
        val scale = LONG_SIDE.toFloat() / max(screenWidth, screenHeight)
        val width = (screenWidth * scale).roundToInt()
        val height = (screenHeight * scale).roundToInt()
        val old = reader
        if (old != null && old.width == width && old.height == height) return@post
        val next = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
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
            current.surface = next.surface
        }
        old?.close()
    }

    fun close() = handler.post {
        closed = true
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
        val now = System.nanoTime() / 1_000_000
        if (detecting || now - lastMs < MIN_INTERVAL_MS) {
            image.close()
            return
        }
        lastMs = now
        image.use(::analyze)
    }

    private fun analyze(image: Image) {
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val luma = greenOf(plane.buffer, width, height, plane.rowStride, plane.pixelStride)
        val area = viewfinder.update(luma, width, height) ?: return

        val left = (area.left * width).roundToInt()
        val top = (area.top * height).roundToInt()
        val w = (area.width * width).roundToInt().coerceAtMost(width - left)
        val h = (area.height * height).roundToInt().coerceAtMost(height - top)
        val picture = crop(plane, height, left, top, w, h)
        val brightness = Brightness.fromLuma(
            ByteBuffer.wrap(luma, top * width + left, luma.size - top * width - left).slice(), w, h, width, 1, 0,
        )
        val held = tilt.read(displayRotation)
        val ratio = zoom
        val time = lastMs

        detecting = true
        detector.detect(InputImage.fromBitmap(picture, 0)).addOnCompleteListener({ it.run() }) { task ->
            detecting = false
            if (closed) {
                finish()
                return@addOnCompleteListener
            }
            if (!task.isSuccessful) return@addOnCompleteListener
            val people = task.result
            val aspect = w.toFloat() / h
            val frame = Frame(
                timeMs = time,
                aspect = aspect,
                focal = focalOverHeight(lensMm, aspect) * ratio,
                rollDeg = held.rollDeg,
                pitchDeg = held.pitchDeg,
                body = people.body,
                faces = people.faces,
                light = people.faces.maxByOrNull { it.box.height }
                    ?.let { Light(brightness.mean(it.box), brightness.mean()) },
                zoom = ratio,
                maxZoom = MAX_ZOOM,
            )
            onAdvice(ScreenAdvice(coach.advise(frame, shot), held.rollDeg, area))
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

    private companion object {
        const val LONG_SIDE = 1200
        const val MIN_INTERVAL_MS = 100L
        const val MAX_ZOOM = 3f
    }
}
