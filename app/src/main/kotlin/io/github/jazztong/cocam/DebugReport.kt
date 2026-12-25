package io.github.jazztong.cocam

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import io.github.jazztong.cocam.cloud.withoutSecrets
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everything from the [DebugLog] in one PDF, so that the user can look through it before sending it to anyone. */
object DebugReport {
    private const val LOG_LINES = "150"

    /** Saves the report among the downloads and lets the user choose where to send it. Call from the main thread. */
    fun send(context: Context) = save(context) { file ->
        if (file == null) {
            Toast.makeText(context, R.string.debug_failed, Toast.LENGTH_LONG).show()
            return@save
        }
        Toast.makeText(context, R.string.debug_saved, Toast.LENGTH_LONG).show()
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, file)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(Intent.createChooser(send, null))
        } catch (_: ActivityNotFoundException) {
            // Nothing to send it with; it is still among the downloads.
        }
    }

    /** @param onEnd called on the main thread, with null when it could not be saved */
    fun save(context: Context, onEnd: (Uri?) -> Unit) {
        val settings = settings(context)
        DebugLog.read { lines, kept, pictures ->
            val file = try {
                store(context) { write(it, settings, lines, kept, pictures) }
            } catch (e: IOException) {
                Log.w("CoCam", "No report", e)
                null
            }
            Handler(Looper.getMainLooper()).post { onEnd(file) }
        }
    }

    private fun settings(context: Context): String {
        val app = context.packageManager.getPackageInfo(context.packageName, 0)
        val screen = context.resources.displayMetrics
        val chatGpt = ChatGpt.get(context)
        val control = when {
            !CameraControl.isOffered(context) -> "not in this build"
            CameraControl.running == null -> "not turned on"
            else -> "turned on"
        }
        return """
            Co Cam ${app.versionName}
            Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}
            Screen: ${screen.widthPixels} x ${screen.heightPixels} at ${screen.densityDpi} dpi
            Language: ${Locale.getDefault()}
            Over other apps: ${Settings.canDrawOverlays(context)}
            Camera control: $control
            ChatGPT: ${chatGpt.status}, advice ${chatGpt.connected}, pictures ${chatGpt.pictures.ready}
            ChatGPT problem: ${chatGpt.pictures.problem?.let(context::getString) ?: "none"} ${chatGpt.pictures.detail}
        """.trimIndent()
    }

    private fun store(context: Context, write: (OutputStream) -> Unit): Uri {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
        val resolver = context.contentResolver
        val details = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "CoCam_debug_$now.pdf")
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details) ?: throw IOException("No storage")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Could not write")).use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun write(
        out: OutputStream, settings: String, lines: List<String>, kept: Map<String, String>, pictures: List<DebugLog.Shown>,
    ) {
        val pages = Pages()
        try {
            pages.title("Settings")
            pages.text(withoutSecrets(settings))
            for ((name, text) in kept) {
                pages.title(name)
                pages.text(text)
            }
            pages.title("What happened")
            pages.text(lines.joinToString("\n"))
            pages.title("Pictures")
            pictures.forEach(pages::picture)
            pages.title("Warnings from the app")
            pages.text(withoutSecrets(warnings()))
            pages.writeTo(out)
        } finally {
            pages.close()
        }
    }

    /** Android only shows an app its own messages. They include why it crashed. */
    private fun warnings() = try {
        val reading = ProcessBuilder("logcat", "-d", "-t", LOG_LINES, "*:W").redirectErrorStream(true).start()
        reading.inputStream.bufferedReader().use { it.readText() }
    } catch (e: IOException) {
        e.toString()
    }

    /** Fills A4 pages from top to bottom. */
    private class Pages {
        private val document = PdfDocument()
        private var page: PdfDocument.Page? = null
        private var number = 0
        private var y = 0f

        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 7.5f }
        private val large = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        }

        fun title(text: String) {
            room(50f)
            y += 26
            page?.canvas?.drawText(text, MARGIN, y, large)
            y += 6
        }

        fun text(text: String) {
            for (line in text.lines()) {
                var rest = line
                do {
                    val fits = small.breakText(rest, true, WIDTH - 2 * MARGIN, null)
                    // Between words where there are any.
                    val space = if (fits < rest.length) rest.lastIndexOf(' ', fits) else -1
                    val end = (if (space > 0) space else fits).coerceIn(minOf(1, rest.length), rest.length)
                    room(LINE)
                    y += LINE
                    page?.canvas?.drawText(rest.substring(0, end), MARGIN, y, small)
                    rest = rest.substring(end).trimStart()
                } while (rest.isNotEmpty())
            }
        }

        fun picture(shown: DebugLog.Shown) {
            val picture = BitmapFactory.decodeFile(shown.file.path) ?: return
            val scale = PICTURE / maxOf(picture.width, picture.height)
            val height = picture.height * scale
            room(height + 5 * LINE)
            y += LINE
            val at = Rect(MARGIN.toInt(), y.toInt(), (MARGIN + picture.width * scale).toInt(), (y + height).toInt())
            page?.canvas?.drawBitmap(picture, null, at, null)
            y += height
            text(shown.caption)
        }

        fun writeTo(out: OutputStream) {
            finish()
            document.writeTo(out)
        }

        fun close() {
            finish()
            document.close()
        }

        private fun room(height: Float) {
            if (page != null && y + height <= HEIGHT - MARGIN) return
            finish()
            page = document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++number).create())
            y = MARGIN
        }

        private fun finish() {
            page?.let(document::finishPage)
            page = null
        }

        private companion object {
            const val WIDTH = 595
            const val HEIGHT = 842
            const val MARGIN = 28f
            const val LINE = 10f
            const val PICTURE = 300f
        }
    }
}
