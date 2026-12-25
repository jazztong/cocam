package io.github.jazztong.picturetest

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.min

/** One way to draw the picture. The [name] keeps what the app remembers about it. */
private enum class Try(val label: String, val setup: Setup, val steps: Int) {
    MEDIUM("768 pixels, 2 steps", Setup(Chip.AI, 768), 2),
    LARGE("1024 pixels, 2 steps", Setup(Chip.AI, 1024), 2),
    MEDIUM_THOROUGH("768 pixels, 2 steps, prepared longer", Setup(Chip.AI, 768, thorough = true), 2),
    GRAPHICS("Graphics chip, 768 pixels, 2 steps", Setup(Chip.GRAPHICS, 768), 2),
    PROCESSOR("Processor, 768 pixels, 2 steps", Setup(Chip.PROCESSOR, 768), 2),
}

/** One screen: fetch the model, draw a person into a photo, and show how long it took. */
class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val files by lazy { ModelFiles(File(filesDir, "model")) }
    private val notes by lazy { getSharedPreferences("notes", MODE_PRIVATE) }

    private lateinit var status: TextView
    private lateinit var before: ImageView
    private lateinit var pictures: LinearLayout
    private lateinit var wishes: RadioGroup
    private lateinit var start: Button
    private lateinit var choose: Button

    private var photo: Bitmap? = null
    private var painter: Pair<Setup, Painter>? = null
    private val results = linkedMapOf<Try, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val gap = (16 * resources.displayMetrics.density).toInt()
        fun text(size: Float) = TextView(this).apply {
            textSize = size
            setPadding(0, gap / 2, 0, gap / 2)
        }
        fun image() = ImageView(this).apply { adjustViewBounds = true }

        status = text(17f).apply { id = R.id.status }
        before = image()
        pictures = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wishes = RadioGroup(this)
        for (label in WISHES.keys) {
            wishes.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = label
            })
        }
        wishes.check(wishes.getChildAt(0).id)
        start = Button(this).apply {
            id = R.id.start
            text = "Start the test"
            setOnClickListener { test() }
        }
        choose = Button(this).apply {
            text = "Use my own photo"
            setOnClickListener { pickPhoto() }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, gap, gap, gap)
            addView(text(24f).apply { text = "Co Cam picture test ${version()}" })
            addView(status)
            listOf(start, pictures, wishes, choose, before).forEach(::addView)
            addView(text(13f).apply {
                text = "Photos stay on this phone. The model is DreamLite by ByteDance, for non-commercial use only " +
                    "(CC BY-NC 4.0), in a version for phones by dror201031 on Hugging Face."
            })
        }
        setContentView(ScrollView(this).apply {
            addView(column)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        })

        // What an older version learned or prepared no longer counts.
        if (notes.getString(VERSION, null) != version()) {
            Painter.forget(this)
            notes.edit().clear().putString(VERSION, version()).commit()
        }
        val closed = noteClosing()
        for (way in Try.entries) notes.getString(RESULT + way.name, null)?.let { results[way] = it }
        status.text = buildString {
            if (files.ready) append("Ready. Tap Start the test.")
            else append("Tap Start the test. It downloads 0.8 GB once, so use Wi-Fi.")
            append(" It goes on when the screen is off, but don't swipe the app away.")
            closed?.let { append("\n\n$it") }
            if (results.isNotEmpty()) append("\n\nLast time:\n\n${results.values.joinToString("\n")}")
        }
    }

    /**
     * A chip that brought the whole app down leaves its name behind. It gets another try as long as it got further than
     * the time before. Returns what to tell about it.
     */
    private fun noteClosing(): String? {
        val name = notes.getString(TRYING, null) ?: return null
        val parts = Painter.preparedParts(this)
        val exit = getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()
        // When the phone tidies up or the app is swiped away, that says nothing about the chip.
        val chipToBlame = exit == null || exit.reason in setOf(
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        )
        val again = chipToBlame && notes.getInt(name, -1) == parts
        notes.edit().remove(TRYING).apply {
            if (chipToBlame) putInt(name, parts)
            if (again) putStringSet(CRASHED, crashed() + name)
        }.commit()
        val reason = exit?.let { "reason ${it.reason}, ${it.description}, ${it.rss / 1000} MB in use" }
        return "The app closed while trying \"${Try.valueOf(name).label}\", after $parts prepared parts ($reason). " +
            if (again) "It got no further than before, so the test now skips it." else "Start the test to go on from there."
    }

    private fun crashed(): Set<String> = notes.getStringSet(CRASHED, null).orEmpty()

    private fun say(text: String) {
        val all = if (results.isEmpty()) text else "$text\n\n${results.values.joinToString("\n")}"
        runOnUiThread { status.text = all }
    }

    private fun busy(busy: Boolean) = runOnUiThread {
        listOf(start, choose).forEach { it.isEnabled = !busy }
        for (i in 0 until wishes.childCount) wishes.getChildAt(i).isEnabled = !busy
        if (!busy) {
            start.text = if (painter != null) "Draw again" else "Try again"
        }
    }

    private fun test() {
        val wish = WISHES.getValue(findViewById<RadioButton>(wishes.checkedRadioButtonId).text.toString())
        results.clear()
        pictures.removeAllViews()
        busy(true)
        KeepRunning.start(this)
        worker.execute {
            try {
                if (!files.ready) {
                    say("Starting the download")
                    files.fetch { done, all -> say("Downloading $done of $all MB. This happens once.") }
                }
                val photo = photo ?: square(BitmapFactory.decodeFile(files.photo.path)).also { show(it, before) }
                photo.also { this.photo = it }
                val (skipped, order) = Try.entries.partition { it.name in crashed() }
                var worked = 0
                for (way in order) {
                    // The slower chips are only there for a phone whose AI chip does not work.
                    if (way.setup.chip != Chip.AI && worked > 0) break
                    if (draw(way, photo, wish)) worked++
                }
                val note = skipped.filter { it.setup.chip == Chip.AI }.joinToString { it.label }
                    .let { if (it.isEmpty()) "" else " Skipped, because the app closed: $it." }
                say((if (worked > 0) "Done." else "No picture yet.") + " Please send me a screenshot of this.$note")
            } catch (e: Throwable) {
                Log.e(TAG, "The test failed", e)
                say("It stopped: ${e.message ?: e}. Tap the button to try again.")
            } finally {
                KeepRunning.stop(this)
                busy(false)
            }
        }
    }

    /** Draws in the given [way] and adds the times to the results. Returns whether it worked. */
    private fun draw(way: Try, photo: Bitmap, wish: String): Boolean {
        notes.edit().putString(TRYING, way.name).commit()
        val tell = { text: String -> say("${way.label}\n$text") }
        val warm = painter?.first == way.setup
        try {
            if (!warm) {
                painter?.second?.close()
                painter = null
                painter = way.setup to Painter(this, files, way.setup, tell)
            }
            val used = painter!!.second
            // The same start for every way, so that the pictures can be compared.
            val drawing = used.draw(photo, wish, way.steps, seed = 7, tell)
            show(drawing.picture, way.label)
            keep(way, buildString {
                appendLine("%s: %.1f seconds".format(way.label, drawing.total))
                appendLine("  " + drawing.seconds.joinToString { (name, seconds) -> "%s %.2f".format(name, seconds) })
                appendLine("  pieces of a step " + drawing.pieceSeconds.joinToString(" ") { "%.2f".format(it) })
                if (!warm) appendLine("  preparing and loading %.0f".format(used.prepareSeconds))
                used.partSeconds().ifEmpty { null }?.let { appendLine("  parts prepared in ${it.joinToString(" ")}") }
                used.shared.forEach { appendLine("  shared with the processor: $it") }
                appendLine("  memory left ${memoryLeft()} MB, ${Build.MODEL}, ${Build.SOC_MODEL}")
            })
            return true
        } catch (e: Throwable) {
            Log.e(TAG, "${way.label} failed", e)
            painter?.second?.close()
            painter = null
            keep(way, "${way.label} did not work: ${e.message?.take(900) ?: e}\n")
            return false
        } finally {
            notes.edit().remove(TRYING).commit()
        }
    }

    private fun keep(way: Try, result: String) {
        results[way] = result
        notes.edit().putString(RESULT + way.name, result).commit()
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName

    private fun memoryLeft() = ActivityManager.MemoryInfo()
        .also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem / 1_000_000

    private fun show(picture: Bitmap, view: ImageView) = runOnUiThread { view.setImageBitmap(picture) }

    private fun show(picture: Bitmap, label: String) = runOnUiThread {
        pictures.addView(TextView(this).apply { text = label })
        pictures.addView(ImageView(this).apply {
            adjustViewBounds = true
            setImageBitmap(picture)
        })
    }

    private fun pickPhoto() {
        val intent = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES)
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
        startActivityForResult(intent, PICK)
    }

    @Deprecated("Fine for one screen")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (request != PICK || result != RESULT_OK) return
        try {
            val picked = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            photo = square(picked).also { show(it, before) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not open the photo", e)
            status.text = "That photo could not be opened. Please pick another one."
        }
    }

    override fun onDestroy() {
        worker.execute { painter?.second?.close() }
        worker.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "PictureTest"
        const val TRYING = "trying"
        const val CRASHED = "crashed"
        const val VERSION = "version"
        const val RESULT = "result_"
        const val PICK = 1
        val WISHES = mapOf(
            "A man on the right" to "man_right",
            "A woman on the left" to "woman_left",
            "A woman in the middle" to "woman_middle",
        )
    }
}

/** The middle of [photo], in the largest size that the model draws. */
fun square(photo: Bitmap): Bitmap {
    val side = min(photo.width, photo.height)
    val middle = Bitmap.createBitmap(photo, (photo.width - side) / 2, (photo.height - side) / 2, side, side)
    return Bitmap.createScaledBitmap(middle, LARGEST, LARGEST, true)
}

private const val LARGEST = 1024
