package io.github.jazztong.cocam

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.scale
import androidx.core.net.toUri
import io.github.jazztong.cocam.cloud.Account
import io.github.jazztong.cocam.cloud.Adviser
import io.github.jazztong.cocam.cloud.CloudException
import io.github.jazztong.cocam.cloud.Loopback
import io.github.jazztong.cocam.cloud.Problem
import io.github.jazztong.cocam.cloud.Web
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/** The user's ChatGPT, if they connect it. Pictures leave the phone only through [ask]. Call from the main thread. */
class ChatGpt private constructor(private val context: Context) {
    var connected by mutableStateOf(false)
        private set
    var asking by mutableStateOf(false)
        private set

    /** Makes real pictures of the best shot, once that is set up too. */
    val pictures by lazy { Pictures(context, openPage = ::openBrowser) }

    /** Whether there is anything to ask. */
    val useful get() = connected || pictures.ready
    val busy get() = asking || pictures.drawing

    /** Why the last question failed, and whether it was answered. */
    private var failure by mutableStateOf<Int?>(null)
    private var advised by mutableStateOf(false)

    val status
        get() = when {
            asking -> ChatGptStatus.LOOKING
            pictures.drawing -> ChatGptStatus.DRAWING
            pictures.made -> ChatGptStatus.DREW
            pictures.problem != null || failure != null -> ChatGptStatus.FAILED
            advised -> ChatGptStatus.ADVISED
            pictures.ready -> ChatGptStatus.READY
            connected -> ChatGptStatus.ADVICE_ONLY
            else -> ChatGptStatus.OFF
        }

    /** Repeats why it failed. */
    fun sayWhy() {
        (pictures.problem ?: failure)?.let(::say)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val account by lazy { Account(Web, SealedVault(context)) }
    private val adviser by lazy { Adviser(Web, account) }
    private var waiting: Loopback? = null

    /** Whether to go on with the sign-in for pictures. OpenAI keeps it apart, but for the user it is one thing. */
    private var picturesNext = false

    init {
        worker.execute { report() }
    }

    /** Opens the browser to sign in. Signing in again starts over. */
    fun connect() {
        waiting?.close()
        picturesNext = false
        Thread {
            var mine: Loopback? = null
            try {
                val loopback = Loopback(page()).also { mine = it }
                main.post { waiting = loopback }
                val pending = account.begin(loopback.redirectUri)
                main.post { if (!openBrowser(pending.url)) loopback.close() }
                val answer = loopback.await(pending)
                account.finish(pending, answer)
                adviser.forgetModel()
                main.post {
                    picturesNext = !pictures.ready
                    say(if (picturesNext) R.string.chatgpt_connected_next else R.string.chatgpt_connected)
                }
            } catch (e: CloudException) {
                explain(e)
            } catch (e: IOException) {
                // Closed by a newer attempt, or no connection.
                Log.w(TAG, "Sign-in ended", e)
                main.post { if (mine === waiting) say(R.string.chatgpt_offline) }
            } finally {
                mine?.close()
                main.post {
                    if (mine === waiting && !pictures.signingIn) {
                        context.stopService(Intent(context, SignInService::class.java))
                    }
                }
                report()
                main.post(::goOn)
            }
        }.start()
    }

    /** Opens the second sign-in once the user is back from the first, because Android opens no page from behind. */
    fun goOn() {
        if (!picturesNext || !MainActivity.visible) return
        picturesNext = false
        pictures.setUp()
    }

    /** What the browser shows at the end. It tries to come back here by itself. */
    private fun page() = """
        <!doctype html><meta name="viewport" content="width=device-width"><title>Co Cam</title>
        <body style="font:20px sans-serif;text-align:center;padding:20vh 24px">
        <p>${context.getString(R.string.chatgpt_page)}</p>
        <p><a href="cocam://back">${context.getString(R.string.chatgpt_open_app)}</a></p>
        <script>location = "cocam://back"</script>
    """.trimIndent()

    private fun openBrowser(url: String): Boolean {
        // Keeps this app awake behind the browser, so that it can hear the answer.
        context.startForegroundService(Intent(context, SignInService::class.java))
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            say(R.string.chatgpt_no_browser)
            false
        }
    }

    fun disconnect() = worker.execute {
        try {
            account.signOut()
        } catch (e: IOException) {
            Log.w(TAG, "Not revoked", e)
        }
        report()
    }

    /**
     * Sends one small copy of the picture and lets the answer lead the guide.
     *
     * @param onEnd called on the main thread when the guide follows the answer, or when there is none
     */
    fun ask(picture: Bitmap?, guide: Guide, onEnd: () -> Unit) {
        if (picture == null || busy) return
        failure = null
        advised = false
        if (!connected) {
            pictures.begin()
            onEnd()
            return
        }
        asking = true
        val aim = guide.aim
        val since = SystemClock.elapsedRealtime()
        DebugLog.show(picture, "Asked ChatGPT about this")
        worker.execute {
            try {
                val plan = adviser.plan(small(picture))
                DebugLog.note("ChatGPT ${adviser.using} answered after ${SystemClock.elapsedRealtime() - since} ms: $plan")
                guide.follow(plan, aim)
                main.post { advised = true }
            } catch (e: CloudException) {
                explain(e)
                main.post { failure = textOf(e.problem) }
            } catch (e: IOException) {
                Log.w(TAG, "No answer", e)
                DebugLog.note("ChatGPT: $e")
                say(R.string.chatgpt_offline)
                main.post { failure = R.string.chatgpt_offline }
            } finally {
                main.post {
                    asking = false
                    pictures.begin()
                    onEnd()
                }
                report()
            }
        }
    }

    private fun small(picture: Bitmap): ByteArray {
        return ByteArrayOutputStream().also { smaller(picture).compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private fun report() {
        val now = account.connected
        main.post { connected = now }
    }

    private fun explain(e: CloudException) {
        Log.w(TAG, "ChatGPT: ${e.message}")
        DebugLog.note("ChatGPT ${e.problem}: ${e.message}")
        say(textOf(e.problem))
    }

    private fun textOf(problem: Problem) = when (problem) {
        Problem.CANCELLED -> R.string.chatgpt_cancelled
        Problem.SIGN_IN_FAILED -> R.string.chatgpt_sign_in_failed
        Problem.SIGNED_OUT -> R.string.chatgpt_signed_out
        Problem.NOT_ELIGIBLE -> R.string.chatgpt_not_eligible
        Problem.LIMIT_REACHED -> R.string.chatgpt_limit
        Problem.BUSY, Problem.BAD_ANSWER -> R.string.chatgpt_busy
    }

    private fun say(text: Int) {
        main.post { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }

    companion object {
        private const val TAG = "CoCam"
        private var instance: ChatGpt? = null

        fun get(context: Context) = instance ?: ChatGpt(context.applicationContext).also { instance = it }
    }
}

/** Sharp enough for ChatGPT, and quick to send and to look at. */
fun smaller(picture: Bitmap): Bitmap {
    val scale = 768f / max(picture.width, picture.height)
    return if (scale >= 1) picture
    else picture.scale((picture.width * scale).roundToInt(), (picture.height * scale).roundToInt())
}
