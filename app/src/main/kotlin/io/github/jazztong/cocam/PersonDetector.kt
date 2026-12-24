package io.github.jazztong.cocam

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import io.github.jazztong.cocam.coach.Body
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Face
import io.github.jazztong.cocam.coach.Pt
import java.io.Closeable
import java.util.concurrent.Executor
import kotlin.math.hypot

data class People(val body: Body?, val faces: List<Face>)

/** Finds the main person's body and everyone's faces. Runs entirely on the phone. */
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
            .setMinFaceSize(0.04f)
            .setExecutor(executor)
            .build(),
    )

    fun detect(image: InputImage): Task<People> {
        val turned = image.rotationDegrees % 180 != 0
        val width = (if (turned) image.height else image.width).toFloat()
        val height = (if (turned) image.width else image.height).toFloat()
        val pose = poses.process(image)
        val face = faces.process(image)
        return Tasks.whenAll(pose, face).continueWith(executor) {
            People(
                body = if (pose.isSuccessful) toBody(pose.result, width, height) else null,
                faces = if (face.isSuccessful) face.result.map { toFace(it, width, height) } else emptyList(),
            )
        }
    }

    override fun close() {
        poses.close()
        faces.close()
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
        fun point(type: Int): Pt? = pose.getPoseLandmark(type)
            ?.takeIf { it.inFrameLikelihood >= MIN_LIKELIHOOD }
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
        val ankles = listOfNotNull(point(PoseLandmark.LEFT_ANKLE), point(PoseLandmark.RIGHT_ANKLE))
        return Body(
            eye = eye,
            shoulder = shoulder,
            shoulderWidth = hypot((left.x - right.x) * width, (left.y - right.y) * height) / height,
            hip = middle(point(PoseLandmark.LEFT_HIP), point(PoseLandmark.RIGHT_HIP)),
            ankle = ankles.maxByOrNull { it.y },
        )
    }

    private companion object {
        const val MIN_LIKELIHOOD = 0.6f
    }
}
