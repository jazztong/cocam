package io.github.jazztong.cocam

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.jazztong.cocam.cloud.Codex
import io.github.jazztong.cocam.cloud.CodexException
import io.github.jazztong.cocam.cloud.Trouble
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.cert.Certificate
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * Pictures of the best shot, made by the user's ChatGPT. OpenAI only allows that through its own Codex program,
 * so that is part of this app. Call from the main thread.
 *
 * @param openPage shows a web page, false when there is no browser
 */
class Pictures(
    private val context: Context,
    private val codex: Codex = codexOf(context),
    private val openPage: (String) -> Boolean,
) {
    var ready by mutableStateOf(codex.signedIn)
        private set
    var signingIn by mutableStateOf(false)
        private set
    var drawing by mutableStateOf(false)
        private set

    /** Whether the last picture that was asked for is there. */
    var made by mutableStateOf(false)
        private set

    /** What went wrong last, for the user. */
    var problem by mutableStateOf<Int?>(null)
        private set

    /** The same as Codex said it. */
    var detail by mutableStateOf("")
        private set

    private val main = Handler(Looper.getMainLooper())
    private val late = Runnable(::giveUp)

    fun setUp() {
        if (signingIn) return
        signingIn = true
        work({
            signingIn = false
            context.stopService(Intent(context, SignInService::class.java))
        }) {
            codex.signIn { page ->
                main.post {
                    if (!openPage(page)) {
                        codex.cancel()
                        say(R.string.chatgpt_no_browser)
                    }
                }
            }
            main.post {
                say(R.string.pictures_ready)
                // Codex ends on a page of its own, so come back from it where Android allows that.
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun cancel() = codex.cancel()

    fun remove() = work({}) { codex.signOut() }

    /** Announces a call of [draw], which needs a moment to get the view. */
    fun begin() {
        if (!ready || drawing) return
        made = false
        problem = null
        detail = ""
        drawing = true
        main.postDelayed(late, BEGIN_MS)
    }

    /** The view never came, as when the camera was closed. */
    private fun giveUp() {
        drawing = false
        problem = R.string.pictures_no_view
    }

    /** The last picture is no longer shown. */
    fun forget() {
        made = false
    }

    /**
     * Makes the picture that [begin] announced.
     *
     * @param onPicture called on the main thread
     */
    fun draw(view: Bitmap?, wish: String, onPicture: (Bitmap) -> Unit) {
        if (view == null || !drawing) return
        main.removeCallbacks(late)
        say(R.string.pictures_drawing)
        val since = SystemClock.elapsedRealtime()
        DebugLog.show(view, "Asked ChatGPT for a picture of this: $wish")
        work({ drawing = false }) {
            val bytes = codex.draw(jpegOf(view), wish)
            val picture = decode(bytes) ?: throw CodexException(Trouble.NO_PICTURE, "${bytes.size} bytes")
            DebugLog.show(picture, "Picture by ChatGPT ${codex.using} after ${SystemClock.elapsedRealtime() - since} ms")
            main.post {
                made = true
                onPicture(picture)
            }
        }
    }

    private fun work(end: () -> Unit, job: () -> Unit) {
        problem = null
        detail = ""
        thread(name = "pictures") {
            val trouble = try {
                job()
                null
            } catch (e: CodexException) {
                e
            } catch (e: IOException) {
                CodexException(Trouble.CANNOT_START, e.toString())
            }
            val signedIn = codex.signedIn
            main.post {
                ready = signedIn
                end()
                if (trouble != null && trouble.trouble != Trouble.CANCELLED) {
                    Log.w("CoCam", "Codex: ${trouble.message}")
                    DebugLog.note("Codex ${trouble.trouble}: ${trouble.message}")
                    problem = textOf(trouble.trouble)
                    detail = trouble.detail.take(1500)
                    say(textOf(trouble.trouble))
                }
            }
        }
    }

    private fun textOf(trouble: Trouble) = when (trouble) {
        Trouble.CANNOT_START -> R.string.pictures_cannot_start
        Trouble.STOPPED -> R.string.pictures_stopped
        Trouble.OFFLINE -> R.string.pictures_offline
        Trouble.CANCELLED -> R.string.chatgpt_cancelled
        Trouble.SIGN_IN_FAILED -> R.string.pictures_sign_in_failed
        Trouble.SIGNED_OUT -> R.string.pictures_signed_out
        Trouble.FREE_PLAN -> R.string.pictures_free_plan
        Trouble.LIMIT_REACHED -> R.string.chatgpt_limit
        Trouble.OUTDATED -> R.string.pictures_outdated
        Trouble.REFUSED -> R.string.pictures_refused
        Trouble.NO_PICTURE -> R.string.pictures_none
        Trouble.TOO_SLOW -> R.string.pictures_slow
    }

    private fun say(text: Int) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val BEGIN_MS = 10_000L
    }
}

/** Codex as it comes with the app. Android only runs programs that were installed with the app, as if they were libraries. */
fun codexOf(context: Context) = Codex(
    File(context.applicationInfo.nativeLibraryDir, "libcodex.so"), File(context.filesDir, "codex"), ::trustedByAndroid,
)

fun trustedByAndroid(): String {
    val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
    // Certificates that someone added to the phone could be used to listen in.
    return store.aliases().toList().filter { it.startsWith("system:") }.joinToString("") { pemOf(store.getCertificate(it)) }
}

fun pemOf(certificate: Certificate) = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte()))
    .encodeToString(certificate.encoded)
    .let { "-----BEGIN CERTIFICATE-----\n$it\n-----END CERTIFICATE-----\n" }

/** Large enough to look at on the whole screen, and no larger. */
private fun decode(bytes: ByteArray): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inSampleSize = max(1, max(options.outWidth, options.outHeight) / 1000)
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

private fun jpegOf(picture: Bitmap): ByteArray =
    ByteArrayOutputStream().also { smaller(picture).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
