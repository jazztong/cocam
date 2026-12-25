package io.github.jazztong.cocam

import android.os.SystemClock
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import io.github.jazztong.cocam.coach.Body
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Face
import io.github.jazztong.cocam.coach.Pt
import io.github.jazztong.cocam.coach.Side
import java.io.Closeable
import java.util.concurrent.Executor
import kotlin.math.hypot

/** @param labels what the place looks like with confidences, or null when it was not looked at this time */
data class People(val body: Body?, val faces: List<Face>, val labels: Map<String, Float>? = null)

/** Finds the main person's body, everyone's faces and what is around them. Runs entirely on the phone. */
class PersonDetector(private val executor: Executor) : Closeable {
    private val poses = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .setExecutor(executor)
            .build(),
    )
    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.03f)
            .setExecutor(executor)
            .build(),
    )

    private val places = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.5f).setExecutor(executor).build(),
    )
    private var lastPlaceMs = 0L

    fun detect(image: InputImage): Task<People> {
        val turned = image.rotationDegrees % 180 != 0
        val width = (if (turned) image.height else image.width).toFloat()
        val height = (if (turned) image.width else image.height).toFloat()
        val pose = poses.process(image)
        val face = faces.process(image)
        // The place changes slowly, so it is looked at less often.
        val now = SystemClock.elapsedRealtime()
        val place = if (now - lastPlaceMs >= PLACE_INTERVAL_MS) places.process(image) else null
        if (place != null) lastPlaceMs = now
        return Tasks.whenAll(listOfNotNull(pose, face, place)).continueWith(executor) {
            People(
                body = if (pose.isSuccessful) toBody(pose.result, width, height) else null,
                faces = if (face.isSuccessful) face.result.map { toFace(it, width, height) } else emptyList(),
                labels = place?.takeIf { it.isSuccessful }?.result?.associate { it.text to it.confidence },
            )
        }
    }

    override fun close() {
        poses.close()
        faces.close()
        places.close()
    }

    private fun toFace(face: com.google.mlkit.vision.face.Face, width: Float, height: Float): Face {
        val b = face.boundingBox
        val left = face.leftEyeOpenProbability
        val right = face.rightEyeOpenProbability
        return Face(
            box = Box(b.left / width, b.top / height, b.right / width, b.bottom / height),
            yawDeg = face.headEulerAngleY,
            // Both must look shut, so a wink or a face in profile does not count as closed.
            eyesOpen = if (left != null && right != null) maxOf(left, right) else null,
        )
    }

    private fun toBody(pose: Pose, width: Float, height: Float): Body? {
        fun point(type: Int, likelihood: Float = MIN_LIKELIHOOD): Pt? = pose.getPoseLandmark(type)
            ?.takeIf { it.inFrameLikelihood >= likelihood }
            ?.let { Pt(it.position.x / width, it.position.y / height) }
            ?.takeIf { it.x in 0f..1f && it.y in 0f..1f }

        fun middle(a: Pt?, b: Pt?): Pt? = when {
            a != null && b != null -> Pt((a.x + b.x) / 2, (a.y + b.y) / 2)
            else -> a ?: b
        }

        val eye = middle(point(PoseLandmark.LEFT_EYE), point(PoseLandmark.RIGHT_EYE)) ?: return null
        val left = point(PoseLandmark.LEFT_SHOULDER) ?: return null
        val right = point(PoseLandmark.RIGHT_SHOULDER) ?: return null
        val shoulder = middle(left, right)!!
        // The coach assumes an upright person; lying down or hanging poses would mislead it.
        if (shoulder.y <= eye.y) return null
        fun side(shoulder: Pt, elbow: Int, wrist: Int, hip: Int, knee: Int, ankle: Int) =
            Side(shoulder, point(elbow), point(wrist), point(hip), point(knee), point(ankle))
        val sides = listOf(
            side(
                left, PoseLandmark.LEFT_ELBOW, PoseLandmark.LEFT_WRIST,
                PoseLandmark.LEFT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.LEFT_ANKLE,
            ),
            side(
                right, PoseLandmark.RIGHT_ELBOW, PoseLandmark.RIGHT_WRIST,
                PoseLandmark.RIGHT_HIP, PoseLandmark.RIGHT_KNEE, PoseLandmark.RIGHT_ANKLE,
            ),
        ).sortedBy { it.shoulder.x }
        val ankles = listOfNotNull(point(PoseLandmark.LEFT_ANKLE), point(PoseLandmark.RIGHT_ANKLE))
        return Body(
            eye = eye,
            shoulder = shoulder,
            shoulderWidth = hypot((left.x - right.x) * width, (left.y - right.y) * height) / height,
            hip = middle(point(PoseLandmark.LEFT_HIP), point(PoseLandmark.RIGHT_HIP)),
            ankle = ankles.maxByOrNull { it.y },
            left = sides[0],
            right = sides[1],
            knees = middle(point(PoseLandmark.LEFT_KNEE, HALF_HIDDEN), point(PoseLandmark.RIGHT_KNEE, HALF_HIDDEN)),
            feet = middle(point(PoseLandmark.LEFT_ANKLE, HALF_HIDDEN), point(PoseLandmark.RIGHT_ANKLE, HALF_HIDDEN)),
            whole = isWhole(pose, height),
        )
    }

    /** Every part from head to feet is clearly there and in its place, which a coat or a car door never manages. */
    private fun isWhole(pose: Pose, height: Float): Boolean {
        val parts = listOf(
            PoseLandmark.LEFT_EYE to PoseLandmark.RIGHT_EYE, PoseLandmark.LEFT_SHOULDER to PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.LEFT_HIP to PoseLandmark.RIGHT_HIP, PoseLandmark.LEFT_KNEE to PoseLandmark.RIGHT_KNEE,
            PoseLandmark.LEFT_ANKLE to PoseLandmark.RIGHT_ANKLE,
        ).map { (left, right) ->
            val a = pose.getPoseLandmark(left) ?: return false
            val b = pose.getPoseLandmark(right) ?: return false
            if (minOf(a.inFrameLikelihood, b.inFrameLikelihood) < 0.97f) return false
            (a.position.y + b.position.y) / 2 / height
        }
        return parts.zipWithNext().all { (upper, lower) -> upper < lower } && parts.last() - parts.first() > 0.4f
    }

    private companion object {
        const val PLACE_INTERVAL_MS = 500L
        const val MIN_LIKELIHOOD = 0.6f
        const val HALF_HIDDEN = 0.3f
    }
}
