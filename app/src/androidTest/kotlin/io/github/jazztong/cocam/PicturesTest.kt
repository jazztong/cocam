package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jazztong.cocam.cloud.Codex
import io.github.jazztong.cocam.cloud.CodexException
import io.github.jazztong.cocam.cloud.Trouble
import io.github.jazztong.cocam.cloud.Tunnel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The real Codex program on Android, with a stand-in for OpenAI. The emulator cannot run the build for phones, and
 * Android stops the build for PCs in an app, so it runs with the rights of the app but without that last rule.
 */
@RunWith(AndroidJUnit4::class)
class PicturesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val home = File(context.filesDir, "codex-test")
    private val made = createBitmap(300, 400).apply { eraseColor(Color.RED) }
    private val openAi = StandIn(instrumentation.context.assets.open("stand-in.p12"), png(made))
    private val codex = Codex(
        home,
        // With all that the phone trusts, to see that Codex can read them.
        { trustedByAndroid() + pemOf(openAi.certificate) },
        { Tunnel { openAi.dial() } },
        ::launch,
    )

    private fun launch(environment: Map<String, String>, folder: File): Process {
        val settings = environment.entries.joinToString(" ") { "${it.key}=${it.value}" }
        val program = File(context.applicationInfo.nativeLibraryDir, "libcodex.so")
        // The path has a "=" in it, which env would take for one more setting. Nice only passes it on.
        val (output, input, errors) = instrumentation.uiAutomation
            .executeShellCommandRwe("run-as ${context.packageName} env $settings nice -n 0 $program app-server")
        return object : Process() {
            private val typing = ParcelFileDescriptor.AutoCloseOutputStream(input)
            private val said = ParcelFileDescriptor.AutoCloseInputStream(output)
            private val complained = ParcelFileDescriptor.AutoCloseInputStream(errors)
            override fun getOutputStream() = typing
            override fun getInputStream() = said
            override fun getErrorStream() = complained
            override fun waitFor() = 0
            override fun waitFor(timeout: Long, unit: TimeUnit) = true
            override fun exitValue() = 0
            // Codex ends when nobody can talk to it any more.
            override fun destroy() = typing.close()
        }
    }

    @After
    fun clear() {
        openAi.close()
        home.deleteRecursively()
    }

    private fun png(picture: Bitmap) =
        ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Test
    fun signsInAndMakesAPicture() {
        codex.signIn(openAi::agree)
        assertTrue(codex.signedIn)
        openAi.refused = setOf("gpt-6-luna")

        var pictures: Pictures? = null
        var picture: Bitmap? = null
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            pictures = Pictures(context, codex) { true }.also {
                assertTrue(it.ready)
                it.begin()
                it.draw(createBitmap(600, 800), "a photo") { result ->
                    picture = result
                    done.countDown()
                }
            }
        }
        assertTrue("${pictures?.detail}", done.await(60, TimeUnit.SECONDS))
        assertTrue(pictures?.made == true)
        assertEquals(300, picture?.width)
        assertEquals(Color.RED, picture?.get(10, 10))
        assertTrue("${openAi.asked}", openAi.asked.any { it.endsWith("/images/edits") })
        assertEquals("gpt-6-luna", openAi.models.first())
        assertTrue("${openAi.models}", openAi.models.any { it != "gpt-6-luna" })
        // The sign-in can be taken away again.
        codex.signOut()
        assertFalse(codex.signedIn)
    }

    @Test
    fun setsUpFromTheApp() {
        lateinit var pictures: Pictures
        instrumentation.runOnMainSync {
            pictures = Pictures(context, codex) { page ->
                thread { openAi.agree(page) }
                true
            }
            assertFalse(pictures.ready)
            pictures.setUp()
        }
        val end = System.currentTimeMillis() + 60_000
        while (pictures.signingIn && System.currentTimeMillis() < end) Thread.sleep(200)
        assertNull(pictures.detail, pictures.problem)
        assertTrue(pictures.ready)
    }

    @Test
    fun saysThatThePlanHasReachedItsLimit() {
        codex.signIn(openAi::agree)
        openAi.overLimit = true
        val trouble = try {
            codex.draw(png(made), "a photo")
            null
        } catch (e: CodexException) {
            e
        }
        assertEquals(trouble?.detail, Trouble.LIMIT_REACHED, trouble?.trouble)
    }

    @Test
    fun opensTheRealSignInPage() {
        var page: String? = null
        val real = Codex(home, ::trustedByAndroid, { Tunnel() }, ::launch)
        val trouble = try {
            real.signIn {
                page = it
                real.cancel()
            }
            null
        } catch (e: CodexException) {
            e
        }
        assertEquals(trouble?.detail, Trouble.CANCELLED, trouble?.trouble)
        assertTrue("$page", page.orEmpty().startsWith("https://auth.openai.com/"))
    }
}
