package io.github.jazztong.cocam

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Brightness
import io.github.jazztong.cocam.coach.Pace
import io.github.jazztong.cocam.coach.Sunset
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Runs the camera and keeps the coach's latest advice as Compose state. */
class CameraSession(private val context: Context) {
    var advice by mutableStateOf<Advice?>(null)
        private set
    var rollDeg by mutableFloatStateOf(0f)
        private set

    /** Width over height of what the camera sees, as shown on screen. */
    var aspect by mutableFloatStateOf(3f / 4)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var zoomRange by mutableStateOf(1f..1f)
        private set
    var failed by mutableStateOf(false)
        private set
    var lastPhoto by mutableStateOf<Uri?>(null)
        private set
    var thumbnail by mutableStateOf<Bitmap?>(null)
        private set
    var saving by mutableStateOf(false)
        private set

    /** What happened to the last photo, in words. */
    var notice by mutableStateOf<String?>(null)
        private set

    val guide = Guide(mainLensMm(context), drawsOnPicture = false)

    private val store = PhotoStore(context)
    private val handler = Handler(Looper.getMainLooper())
    private val main = ContextCompat.getMainExecutor(context)

    // Never shut down: a detection still finishing after close() would crash on a stopped executor.
    // Its one thread ends by itself when idle.
    private val worker = ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue())
        .apply { allowCoreThreadTimeOut(true) }
    private val detector = PersonDetector(context, worker)
    private val tilt = TiltSensor(context)

    private val sameShape = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .build()
    private val preview = Preview.Builder().setResolutionSelector(sameShape).build()
    private val capture = ImageCapture.Builder()
        .setResolutionSelector(sameShape)
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .build()
    private val analysis = ImageAnalysis.Builder().setResolutionSelector(sameShape).build()

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null

    @Volatile private var displayRotation = Surface.ROTATION_0
    @Volatile private var closed = false

    /** Only touched on [worker]. */
    private var detecting = false
    private val pace = Pace()
    private val heat = PhoneHeat(context)

    suspend fun start(owner: LifecycleOwner, view: PreviewView) {
        try {
            val provider = ProcessCameraProvider.awaitInstance(context).also { this.provider = it }
            if (closed) return
            preview.surfaceProvider = view.surfaceProvider
            analysis.setAnalyzer(worker, ::analyze)
            provider.unbindAll()
            val camera = provider.bindToLifecycle(
                owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis,
            )
            this.camera = camera
            camera.cameraInfo.zoomState.observe(owner) {
                zoom = it.zoomRatio
                zoomRange = it.minZoomRatio..it.maxZoomRatio
            }
            failed = false
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Camera did not start", e)
            failed = true
        }
    }

    fun startSensors() = tilt.start()

    fun stopSensors() = tilt.stop()

    fun rotateTo(rotation: Int) {
        displayRotation = rotation
        preview.targetRotation = rotation
        capture.targetRotation = rotation
        analysis.targetRotation = rotation
    }

    fun zoomTo(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(zoomRange))
    }

    /**
     * @param copy what is on screen now. It is saved instead when the camera fails to deliver a photo,
     * which some phones do to apps other than their own.
     */
    fun takePhoto(copy: Bitmap?) {
        if (saving) return
        saving = true
        notice = context.getString(R.string.saving)
        var settled = false
        var copyUri: Uri? = null // Only touched on the worker.

        fun useCopy(reason: String) {
            if (settled) return
            settled = true
            Log.w(TAG, "Camera gave no photo: $reason")
            worker.execute {
                try {
                    val uri = store.save(copy ?: throw IOException("no preview"))
                    copyUri = uri
                    saved(uri, context.getString(R.string.saved_copy, reason))
                } catch (e: Exception) {
                    Log.e(TAG, "Copy not saved", e)
                    main.execute {
                        saving = false
                        notice = context.getString(R.string.save_failed, "$reason, ${e.message}")
                    }
                }
            }
        }

        val output = ImageCapture.OutputFileOptions.Builder(store.resolver, store.album, store.details()).build()
        try {
            capture.takePicture(output, main, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    settled = true
                    val uri = result.savedUri
                    worker.execute {
                        // The photo came after all, only late, and is better than the copy.
                        copyUri?.let { store.resolver.delete(it, null, null) }
                        saved(uri, context.getString(R.string.saved))
                    }
                }

                override fun onError(e: ImageCaptureException) {
                    Log.e(TAG, "Capture failed", e)
                    useCopy("error ${e.imageCaptureError}: ${e.cause?.message ?: e.message}")
                }
            })
        } catch (e: IllegalStateException) {
            useCopy(e.message ?: "camera not ready")
        }
        handler.postDelayed({ useCopy("no answer") }, CAPTURE_TIMEOUT_MS)
    }

    private fun saved(uri: Uri?, message: String) {
        val small = uri?.let(store::thumbnail)
        main.execute {
            lastPhoto = uri
            thumbnail = small
            saving = false
            notice = message
        }
    }

    fun clearNotice() {
        notice = null
    }

    fun close() {
        closed = true
        provider?.unbind(preview, capture, analysis)
        analysis.clearAnalyzer()
        worker.execute { if (!detecting) detector.close() }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || closed) {
            proxy.close()
            return
        }
        val now = SystemClock.elapsedRealtime()
        pace.ease = heat.read()
        val glance = proxy.planes[0].run {
            Pace.glance { x, y ->
                buffer.get((y * proxy.height).toInt() * rowStride + (x * proxy.width).toInt() * pixelStride).toInt() and 0xFF
            }
        }
        if (!pace.isDue(glance, now)) {
            proxy.close()
            return
        }
        pace.looked(glance, now)
        val rotation = proxy.imageInfo.rotationDegrees
        val held = tilt.read(displayRotation)
        val turned = rotation % 180 != 0
        val shape = if (turned) proxy.height.toFloat() / proxy.width else proxy.width.toFloat() / proxy.height
        val luma = proxy.planes[0]
        val brightness = Brightness.fromLuma(
            luma.buffer, proxy.width, proxy.height, luma.rowStride, luma.pixelStride, rotation,
        )
        val color = { x: Float, y: Float -> colorOf(proxy, x, y, rotation) }
        val sunset = Sunset.find(color)
        val time = proxy.imageInfo.timestamp / 1_000_000
        val ratio = zoom

        detecting = true
        detector.detect(InputImage.fromMediaImage(media, rotation), color, pace.secondaryMs(now)).addOnCompleteListener(DIRECT) { task ->
            detecting = false
            proxy.close()
            if (closed) {
                detector.close()
                return@addOnCompleteListener
            }
            if (!task.isSuccessful) return@addOnCompleteListener
            val next = guide.advise(
                task.result, brightness, sunset, held, time, shape, ratio, zoomRange.endInclusive,
            )
            main.execute {
                advice = next
                aspect = shape
                rollDeg = held.rollDeg
            }
        }
    }

    /** The color at a place in the upright picture, from the camera's brightness and color planes. */
    private fun colorOf(proxy: ImageProxy, x: Float, y: Float, rotation: Int): Int {
        val (atX, atY) = when (rotation) {
            90 -> y to 1 - x
            180 -> 1 - x to 1 - y
            270 -> 1 - y to x
            else -> x to y
        }
        fun read(plane: Int, width: Int, height: Int) = proxy.planes[plane].run {
            buffer.get((atY * height).toInt() * rowStride + (atX * width).toInt() * pixelStride).toInt() and 0xFF
        }
        val luma = read(0, proxy.width, proxy.height)
        val u = read(1, proxy.width / 2, proxy.height / 2) - 128
        val v = read(2, proxy.width / 2, proxy.height / 2) - 128
        fun channel(value: Float) = value.roundToInt().coerceIn(0, 255)
        return channel(luma + 1.402f * v) shl 16 or (channel(luma - 0.344f * u - 0.714f * v) shl 8) or channel(luma + 1.772f * u)
    }

    private companion object {
        const val TAG = "CoCam"
        const val CAPTURE_TIMEOUT_MS = 6_000L
        val DIRECT = Executor { it.run() }
    }
}
