package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import io.github.jazztong.cocam.cloud.Codex
import io.github.jazztong.cocam.cloud.CodexException
import io.github.jazztong.cocam.cloud.Trouble
import io.github.jazztong.cocam.cloud.Tunnel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The real Codex program on Android, with a stand-in for OpenAI. */
@RunWith(AndroidJUnit4::class)
class PicturesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val home = File(context.filesDir, "codex-test")
    private val made = createBitmap(300, 400).apply { eraseColor(Color.RED) }
    private val openAi = StandIn(instrumentation.context.assets.open("stand-in.p12"), png(made))
    private val codex = Codex(
        File(context.applicationInfo.nativeLibraryDir, "libcodex.so"), home,
        // With all that the phone trusts, to see that Codex can read them.
        { trustedByAndroid() + pemOf(openAi.certificate) },
        { Tunnel { openAi.dial() } },
    )

    @After
    fun clear() {
        openAi.close()
        saveFacts()
        home.deleteRecursively()
    }

    /** What decides whether Android runs a program, for when it does not. */
    private fun saveFacts() {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val device = UiDevice.getInstance(instrumentation)
        val facts = listOf(
            "getprop ro.product.cpu.abilist", "getprop ro.dalvik.vm.native.bridge", "getprop ro.enable.native.bridge.exec",
            "ls -l /proc/sys/fs/binfmt_misc", "ls -lZ ${context.applicationInfo.nativeLibraryDir}",
            "logcat -d -v brief -t 2000 -e type=1326|avc:.*codex|libcodex|ndk_translation|berberis",
        ).joinToString("\n") { "$ $it\n${device.executeShellCommand(it)}" }
        File(folder).mkdirs()
        File(folder, "codex.txt").writeText(facts)
    }

    private fun png(picture: Bitmap) =
        ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Test
    fun signsInAndMakesAPicture() {
        codex.signIn(openAi::agree)
        assertTrue(codex.signedIn)

        var pictures: Pictures? = null
        var picture: Bitmap? = null
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            pictures = Pictures(context, codex) { true }.also {
                assertTrue(it.ready)
                it.draw(createBitmap(600, 800), "a photo") { result ->
                    picture = result
                    done.countDown()
                }
            }
        }
        assertTrue("${pictures?.detail}", done.await(60, TimeUnit.SECONDS))
        assertEquals(300, picture?.width)
        assertEquals(Color.RED, picture?.get(10, 10))
        assertTrue("${openAi.asked}", openAi.asked.any { it.endsWith("/images/edits") })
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
        val real = codexOf(context)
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
        assertNotNull(InetAddress.getByName("auth.openai.com"))
    }
}
