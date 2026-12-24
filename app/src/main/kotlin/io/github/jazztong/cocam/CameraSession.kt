package io.github.jazztong.cocam

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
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
import io.github.jazztong.cocam.coach.Coach
import io.github.jazztong.cocam.coach.Frame
import io.github.jazztong.cocam.coach.Light
import io.github.jazztong.cocam.coach.Placement
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.focalOverHeight
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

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

    @Volatile var shot = Shot.AUTO
    @Volatile var placement = Placement.CENTER

    private val main = ContextCompat.getMainExecutor(context)

    // Never shut down: a detection still finishing after close() would crash on a stopped executor.
    // Its one thread ends by itself when idle.
    private val worker = ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue())
        .apply { allowCoreThreadTimeOut(true) }
    private val detector = PersonDetector(worker)
    private val tilt = TiltSensor(context)
    private val coach = Coach()

    private val sameShape = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .build()
    private val preview = Preview.Builder().setResolutionSelector(sameShape).build()
    private val capture = ImageCapture.Builder()
        .setResolutionSelector(sameShape)
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        .build()
    private val analysis = ImageAnalysis.Builder().setResolutionSelector(sameShape).build()

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null

    @Volatile private var lensMm = DEFAULT_LENS_MM
    @Volatile private var displayRotation = Surface.ROTATION_0
    @Volatile private var closed = false

    /** Only touched on [worker]. */
    private var detecting = false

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
            lensMm = equivalentMm(camera)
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

    fun takePhoto(onError: () -> Unit) {
        val details = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "CoCam_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/CoCam")
        }
        val output = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, details,
        ).build()
        capture.takePicture(output, main, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                lastPhoto = result.savedUri
            }

            override fun onError(e: ImageCaptureException) {
                Log.e(TAG, "Photo not saved", e)
                onError()
            }
        })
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
        val rotation = proxy.imageInfo.rotationDegrees
        val held = tilt.read(displayRotation)
        val turned = rotation % 180 != 0
        val shape = if (turned) proxy.height.toFloat() / proxy.width else proxy.width.toFloat() / proxy.height
        val luma = proxy.planes[0]
        val brightness = Brightness.fromLuma(
            luma.buffer, proxy.width, proxy.height, luma.rowStride, luma.pixelStride, rotation,
        )
        val time = proxy.imageInfo.timestamp / 1_000_000
        val ratio = zoom

        detecting = true
        detector.detect(InputImage.fromMediaImage(media, rotation)).addOnCompleteListener(DIRECT) { task ->
            detecting = false
            proxy.close()
            if (closed) {
                detector.close()
                return@addOnCompleteListener
            }
            if (!task.isSuccessful) return@addOnCompleteListener
            val people = task.result
            val frame = Frame(
                timeMs = time,
                aspect = shape,
                focal = focalOverHeight(lensMm, shape) * ratio,
                rollDeg = held.rollDeg,
                pitchDeg = held.pitchDeg,
                body = people.body,
                faces = people.faces,
                light = people.faces.maxByOrNull { it.box.height }
                    ?.let { Light(brightness.mean(it.box), brightness.mean()) },
                zoom = ratio,
                maxZoom = zoomRange.endInclusive,
            )
            val next = coach.advise(frame, shot, placement)
            main.execute {
                advice = next
                aspect = shape
                rollDeg = held.rollDeg
            }
        }
    }

    /** The main lens as a 35 mm equivalent, which is what 1x zoom means. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun equivalentMm(camera: Camera): Float {
        val info = Camera2CameraInfo.from(camera.cameraInfo)
        val focal = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensor = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (focal == null || sensor == null) return DEFAULT_LENS_MM
        val mm = focal * FULL_FRAME_DIAGONAL_MM / hypot(sensor.width, sensor.height)
        // Some phones report nonsense here; every main phone lens falls in this range.
        return if (mm in 18f..35f) mm else DEFAULT_LENS_MM
    }

    private companion object {
        const val TAG = "CoCam"
        const val DEFAULT_LENS_MM = 23f
        const val FULL_FRAME_DIAGONAL_MM = 43.27f
        val DIRECT = Executor { it.run() }
    }
}
