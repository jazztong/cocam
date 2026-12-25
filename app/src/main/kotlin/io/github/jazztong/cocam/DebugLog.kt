package io.github.jazztong.cocam

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.graphics.scale
import io.github.jazztong.cocam.cloud.withoutSecrets
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Remembers what the guide saw and said while the user has the debug mode on, to find out why it was wrong.
 * It stays in the app's private storage, and leaves the phone only when the user sends the [DebugReport].
 */
object DebugLog {
    var on by mutableStateOf(false)
        private set

    /** One picture, and what was noted about it. */
    class Shown(val file: File, val caption: String)

    private const val TAG = "CoCam"
    private const val KEY = "on"
    private const val LINES = 600
    private const val PICTURES = 20
    private const val PICTURE_SIDE = 480f
    private const val PICTURE_EVERY_MS = 3_000L
    private const val ADVICE_EVERY_MS = 700L
    private const val DETAILS_EVERY_MS = 10_000L

    /** Everything that touches the files happens here, in order. */
    private val worker = Executors.newSingleThreadExecutor()
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT)
    private val latest = ConcurrentHashMap<String, String>()
    private var folder: File? = null

    // Only used by the callers of saw, on the main thread.
    private var saidMs = 0L
    private var pictureMs = 0L
    private var said = ""
    private var pictured = ""

    /** Call before anything else. */
    fun open(context: Context) {
        if (folder != null) return
        folder = File(context.filesDir, "debug")
        on = settings(context).getBoolean(KEY, false)
    }

    /** Turning it off deletes everything it kept. */
    fun turn(context: Context, wanted: Boolean) {
        open(context)
        settings(context).edit { putBoolean(KEY, wanted) }
        on = wanted
        latest.clear()
        said = ""
        pictured = ""
        saidMs = 0
        pictureMs = 0
        val folder = folder ?: return
        worker.execute { folder.deleteRecursively() }
        if (wanted) note("Debug mode on")
    }

    private fun settings(context: Context) = context.getSharedPreferences("debug", Context.MODE_PRIVATE)

    fun note(text: String) {
        if (!on) return
        val line = "${LocalDateTime.now().format(clock)}  ${withoutSecrets(text).replace("\n", " | ")}\n"
        write { File(it, "log.txt").appendText(line) }
    }

    /** Notes something that is checked all the time, only when it is not the same as before. */
    fun noteChange(name: String, text: String) {
        if (on && latest.put(name, text) != text) note("$name: $text")
    }

    /** Keeps the last version of something long, such as what is on the camera's screen. */
    fun keep(name: String, text: String) {
        if (!on || latest.put("kept $name", text) == text) return
        val clean = withoutSecrets(text)
        write { File(it, "$name.txt").writeText(clean) }
    }

    /**
     * Notes the advice when it changes, with a picture of what it was about. Call from the main thread.
     *
     * @param words the advice as the user reads it
     * @param more what else led to it
     */
    fun saw(advice: Advice, words: String, more: String, picture: () -> Bitmap?) {
        if (!on) return
        val now = SystemClock.elapsedRealtime()
        val key = "${advice.shot} ${advice.scene} ${advice.instruction.move} $words"
        val changed = key != said && now - saidMs >= ADVICE_EVERY_MS
        if (!changed && now - saidMs < DETAILS_EVERY_MS) return
        said = key
        saidMs = now
        val line = "“$words” ${describe(advice)} $more"
        note(line)
        if (key != pictured && now - pictureMs >= PICTURE_EVERY_MS) {
            pictured = key
            pictureMs = now
            show(picture() ?: return, line)
        }
    }

    /** Keeps a small copy of a picture. */
    fun show(picture: Bitmap, caption: String) {
        if (!on) return
        val clean = "${LocalDateTime.now().format(clock)}  ${withoutSecrets(caption)}"
        val name = "%020d".format(Locale.ROOT, System.nanoTime())
        write { folder ->
            val small = PICTURE_SIDE / max(picture.width, picture.height)
            val copy = if (small >= 1) picture
            else picture.scale((picture.width * small).roundToInt(), (picture.height * small).roundToInt())
            File(folder, "$name.jpg").outputStream().use { copy.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            File(folder, "$name.caption").writeText(clean)
            picturesIn(folder).dropLast(PICTURES).forEach {
                it.delete()
                it.captionFile.delete()
            }
        }
    }

    private fun write(job: (File) -> Unit) {
        val folder = folder ?: return
        worker.execute {
            // It may have been turned off in the meantime.
            if (!on) return@execute
            try {
                folder.mkdirs()
                job(folder)
            } catch (e: IOException) {
                Log.w(TAG, "Not logged", e)
            }
        }
    }

    /** Runs [use] on a background thread, once everything noted so far is in the files. */
    fun read(use: (lines: List<String>, kept: Map<String, String>, pictures: List<Shown>) -> Unit) {
        val folder = folder ?: return
        worker.execute {
            val texts = folder.listFiles { file -> file.extension == "txt" }.orEmpty().associateBy { it.nameWithoutExtension }
            use(
                texts["log"]?.readLines().orEmpty().takeLast(LINES),
                texts.minus("log").toSortedMap().mapValues { it.value.readText() },
                picturesIn(folder).map { Shown(it, it.captionFile.takeIf(File::exists)?.readText().orEmpty()) },
            )
        }
    }

    private fun picturesIn(folder: File) = folder.listFiles { file -> file.extension == "jpg" }.orEmpty().sortedBy { it.name }

    private val File.captionFile get() = File(parentFile, "$nameWithoutExtension.caption")

    private fun describe(advice: Advice) = listOfNotNull(
        "${advice.instruction.move} %.2f".format(Locale.ROOT, advice.instruction.amount),
        "shot ${advice.shot}", "scene ${advice.scene}", "camera ${advice.mode}",
        advice.zoom?.let { "best zoom $it" }, advice.score?.let { "score $it" }, "passed ${advice.passed}",
        advice.lightTip?.let { "light $it" }, advice.subject?.let { "person ${textOf(it)}" }, advice.target?.let { "place ${textOf(it)}" },
        advice.view?.let { "frame ${textOf(it)}" }, advice.posture?.let { "pose $it" }, advice.tip?.let { "tip $it" },
        "sunset".takeIf { advice.sunset }, advice.skyFirst?.let { if (it) "sky first" else "land first" }, "natural".takeIf { advice.candid },
        advice.arrangement?.let { "together $it" }, "family".takeIf { advice.family }, advice.thing?.let { "of a $it" }, "dark".takeIf { advice.dark },
    ).joinToString(", ")

    fun textOf(box: Box) = "%.2f,%.2f to %.2f,%.2f".format(Locale.ROOT, box.left, box.top, box.right, box.bottom)
}
