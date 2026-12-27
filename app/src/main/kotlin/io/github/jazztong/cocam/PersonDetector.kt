package io.github.jazztong.cocam

import android.content.Context
import android.os.SystemClock
import android.util.Log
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
import io.github.jazztong.cocam.coach.Someone
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * @param body of the main person
 * @param labels what the place looks like with confidences, or null when it was not looked at this time
 * @param everyone also those who look away or are half hidden, from the last time it was looked at
 */
data class People(
    val body: Body?, val faces: List<Face>, val labels: Map<String, Float>? = null, val everyone: List<Someone> = emptyList(),
)

/** Finds everyone, the main person's body, the faces and what is around them. Runs entirely on the phone. */
class PersonDetector(context: Context, private val executor: Executor) : Closeable {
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

    private val finderThread = Executors.newSingleThreadExecutor()
    private val finder = Tasks.call(finderThread) { PeopleFinder(context.applicationContext) }
    private val stances = Tasks.call(finderThread) { StanceFinder(context.applicationContext) }
    private var everyone = emptyList<Someone>()
    private var lastEveryoneMs = 0L

    /**
     * @param color of a place in the upright picture, both from 0 to 1. It is read until the task is done.
     * @param everyoneMs how old the answer to who is there and what the place looks like may get
     */
    fun detect(image: InputImage, color: (Float, Float) -> Int, everyoneMs: Long = EVERYONE_INTERVAL_MS): Task<People> {
        val turned = image.rotationDegrees % 180 != 0
        val width = (if (turned) image.height else image.width).toFloat()
        val height = (if (turned) image.width else image.height).toFloat()
        val pose = poses.process(image)
        val face = faces.process(image)
        // The place changes slowly, so it is looked at less often.
        val now = SystemClock.elapsedRealtime()
        val place = if (now - lastPlaceMs >= maxOf(PLACE_INTERVAL_MS, everyoneMs)) places.process(image) else null
        if (place != null) lastPlaceMs = now
        val all = if (now - lastEveryoneMs >= everyoneMs) {
            finder.onSuccessTask(finderThread) {
                Tasks.forResult(withStances(it.find(width / height, color), width / height, now, color))
            }
        } else null
        if (all != null) lastEveryoneMs = now
        return Tasks.whenAllComplete(listOfNotNull(pose, face, place, all)).continueWith(executor) {
            if (all != null) everyone = if (all.isSuccessful) all.result else emptyList()
            if (all?.exception != null) Log.w("CoCam", "Looking for people failed", all.exception)
            People(
                body = if (pose.isSuccessful) pose.result.toBody(width, height) else null,
                faces = if (face.isSuccessful) face.result.map { toFace(it, width, height) } else emptyList(),
                labels = place?.takeIf { it.isSuccessful }?.result?.associate { it.text to it.confidence },
                everyone = everyone,
            )
        }
    }

    /** Knowing where everyone is matters more, so that is kept when this fails. */
    private fun withStances(people: List<Someone>, aspect: Float, now: Long, color: (Float, Float) -> Int) =
        runCatching { stances.result.add(people, aspect, now, color) }
            .onFailure { Log.w("CoCam", "Looking at how people stand failed", it) }
            .getOrDefault(people)

    override fun close() {
        poses.close()
        faces.close()
        places.close()
        finder.addOnSuccessListener(finderThread) { it.close() }
        stances.addOnSuccessListener(finderThread) { it.close() }.addOnCompleteListener(finderThread) { finderThread.shutdown() }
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

    private companion object {
        const val PLACE_INTERVAL_MS = 500L
        const val EVERYONE_INTERVAL_MS = 300L
    }
}

private fun Pose.toBody(width: Float, height: Float) = bodyOf(width, height) { type ->
    getPoseLandmark(type)?.let { Mark(it.position.x, it.position.y, it.inFrameLikelihood) }
}

/** A point of a body, in the same unit as the size of its picture. */
internal class Mark(val x: Float, val y: Float, val likelihood: Float)

/**
 * Null when no head and shoulders can be seen.
 *
 * @param mark by the numbers of [PoseLandmark]
 */
internal fun bodyOf(width: Float, height: Float, mark: (Int) -> Mark?): Body? {
    fun point(type: Int, likelihood: Float = MIN_LIKELIHOOD): Pt? = mark(type)
        ?.takeIf { it.likelihood >= likelihood }
        ?.let { Pt(it.x / width, it.y / height) }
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
        whole = isWhole(height, mark),
    )
}

/** Every part from head to feet is clearly there and in its place, which a coat or a car door never manages. */
private fun isWhole(height: Float, mark: (Int) -> Mark?): Boolean {
    val parts = listOf(
        PoseLandmark.LEFT_EYE to PoseLandmark.RIGHT_EYE, PoseLandmark.LEFT_SHOULDER to PoseLandmark.RIGHT_SHOULDER,
        PoseLandmark.LEFT_HIP to PoseLandmark.RIGHT_HIP, PoseLandmark.LEFT_KNEE to PoseLandmark.RIGHT_KNEE,
        PoseLandmark.LEFT_ANKLE to PoseLandmark.RIGHT_ANKLE,
    ).map { (left, right) ->
        val a = mark(left) ?: return false
        val b = mark(right) ?: return false
        if (minOf(a.likelihood, b.likelihood) < 0.97f) return false
        (a.y + b.y) / 2 / height
    }
    return parts.zipWithNext().all { (upper, lower) -> upper < lower } && parts.last() - parts.first() > 0.4f
}

private const val MIN_LIKELIHOOD = 0.6f
private const val HALF_HIDDEN = 0.3f
