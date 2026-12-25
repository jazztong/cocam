package io.github.jazztong.cocam.cloud

import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Instruction
import io.github.jazztong.cocam.coach.Move
import io.github.jazztong.cocam.coach.Posture
import io.github.jazztong.cocam.coach.Shot
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CodexTest {
    /** Plays the Codex program: answers each message with the lines that [reply] gives, and ends on null. */
    private class Program(private val reply: (JSONObject) -> List<String>?) : Process() {
        private val ended = CountDownLatch(1)
        private val commands = PipedInputStream(1 shl 16)
        private val typing = PipedOutputStream(commands)
        private val lines = PipedInputStream(1 shl 16)
        private val printing = PipedOutputStream(lines)

        init {
            thread(isDaemon = true) {
                for (line in commands.bufferedReader().lineSequence()) {
                    val answers = reply(JSONObject(line)) ?: break
                    answers.forEach { printing.write("$it\n".encodeToByteArray()) }
                    printing.flush()
                }
                destroy()
            }
        }

        override fun getOutputStream() = typing
        override fun getInputStream() = lines
        override fun getErrorStream(): InputStream = "\u001B[31mERROR\u001B[0m it broke".byteInputStream()
        override fun waitFor(): Int = ended.await().let { 159 }
        override fun waitFor(timeout: Long, unit: TimeUnit) = ended.await(timeout, unit)
        override fun exitValue() = 159
        override fun destroy() {
            printing.close()
            ended.countDown()
        }
    }

    private val home: File = Files.createTempDirectory("codex").toFile()
    private var planType = "plus"
    private val models = mutableListOf<String>()

    @After
    fun clear() {
        home.deleteRecursively()
    }

    private fun codex(turn: (Int) -> List<String>?) = Codex(home, { "" }) { _, _ ->
        Program { message ->
            val id = message.optInt("id")
            fun result(json: String) = listOf("""{"id":$id,"result":$json}""")
            when (message.optString("method")) {
                "initialize", "account/logout" -> result("{}")
                "account/read" -> result("""{"account":{"type":"chatgpt","planType":"$planType"}}""")
                "account/login/start" ->
                    result("""{"loginId":"one","authUrl":"https://auth.openai.com/x"}""") +
                        """{"method":"account/login/completed","params":{"loginId":"one","success":true}}"""
                "model/list" -> result(MODELS.replace("\n", ""))
                "thread/start" -> {
                    models += message.getJSONObject("params").getString("model")
                    result("""{"thread":{"id":"t"}}""")
                }
                "turn/start" -> turn(id)
                else -> emptyList()
            }
        }
    }

    private fun troubleOf(call: () -> Unit) = try {
        call()
        fail("no trouble")
        throw AssertionError()
    } catch (e: CodexException) {
        e
    }

    @Test
    fun handsOverThePictureAndLeavesNothingBehind() {
        val picture = byteArrayOf(1, 2, 3)
        val codex = codex { id ->
            val made = Base64.getEncoder().encodeToString(picture)
            listOf(
                """{"id":$id,"result":{}}""",
                """{"id":"ask","method":"item/commandExecution/requestApproval","params":{}}""",
                """{"method":"item/completed","params":{"item":{"type":"imageGeneration","status":"completed","result":"$made"}}}""",
            )
        }
        assertArrayEquals(picture, codex.draw(byteArrayOf(9), "a photo"))
        assertFalse(File(home, "work").exists())
    }

    @Test
    fun goesOnWithTheNextModelWhenOneIsRefused() {
        val codex = codex { id ->
            val end = if (models.last() == "gpt-9-luna") {
                """{"method":"turn/completed","params":{"turn":{"error":{"message":"No","codexErrorInfo":"modelNotFound"}}}}"""
            } else {
                """{"method":"item/completed","params":{"item":{"type":"imageGeneration","result":"AQID"}}}"""
            }
            listOf("""{"id":$id,"result":{}}""", end)
        }
        repeat(2) { assertArrayEquals(byteArrayOf(1, 2, 3), codex.draw(byteArrayOf(9), "a photo")) }
        assertEquals("the quickest first, then the one that worked", listOf("gpt-9-luna", "gpt-9-sol", "gpt-9-sol"), models)
    }

    @Test
    fun saysWhyThereIsNoPicture() {
        fun failing(info: String) = troubleOf {
            codex { id ->
                val error = """{"message":"Sorry","codexErrorInfo":$info}"""
                listOf(
                    """{"id":$id,"result":{}}""",
                    """{"method":"turn/completed","params":{"turn":{"status":"failed","error":$error}}}""",
                )
            }.draw(byteArrayOf(9), "a photo")
        }
        assertEquals(Trouble.LIMIT_REACHED, failing("\"usageLimitExceeded\"").trouble)
        assertEquals(Trouble.REFUSED, failing("\"modelNotFound\"").trouble)
        val other = failing("""{"httpConnectionFailed":{"httpStatusCode":500}}""")
        assertEquals(Trouble.NO_PICTURE, other.trouble)
        assertTrue(other.detail, other.detail.startsWith("Sorry"))
    }

    @Test
    fun tellsAProgramThatNeverRanFromOneThatStopped() {
        val never = Codex(home, { "" }) { _, _ -> Program { null } }
        val trouble = troubleOf { never.draw(byteArrayOf(9), "a photo") }
        assertEquals(Trouble.CANNOT_START, trouble.trouble)
        assertEquals("exit 159\nERROR it broke", trouble.detail)
        val missing = Codex(home, { "" }) { _, _ -> throw IOException("not found") }
        assertEquals(Trouble.CANNOT_START, troubleOf { missing.draw(byteArrayOf(9), "a photo") }.trouble)
        assertEquals(Trouble.STOPPED, troubleOf { codex { null }.draw(byteArrayOf(9), "a photo") }.trouble)
    }

    @Test
    fun refusesAFreePlan() {
        val codex = codex { emptyList() }
        var page = ""
        codex.signIn { page = it }
        assertEquals("https://auth.openai.com/x", page)
        planType = "free"
        assertEquals(Trouble.FREE_PLAN, troubleOf { codex.signIn {} }.trouble)
    }

    @Test
    fun tunnelServesOnlyCodexAndOnlyOpenAi() {
        ServerSocket(0).use { remote ->
            thread(isDaemon = true) {
                while (!remote.isClosed) try {
                    remote.accept().use { it.getOutputStream().write("hello".encodeToByteArray()) }
                } catch (_: IOException) {
                    break
                }
            }
            Tunnel { if (it == "down.openai.com") throw IOException("no way") else Socket("127.0.0.1", remote.localPort) }.use { tunnel ->
                val url = URI(tunnel.url)
                val key = Base64.getEncoder().encodeToString(url.userInfo.encodeToByteArray())
                fun ask(target: String, key: String?) = Socket(url.host, url.port).use {
                    val login = key?.let { "Proxy-Authorization: Basic $it\r\n" }.orEmpty()
                    it.getOutputStream().write("CONNECT $target HTTP/1.1\r\nHost: $target\r\n$login\r\n".encodeToByteArray())
                    it.getInputStream().readBytes().decodeToString()
                }
                assertTrue(ask("chatgpt.com:443", key).endsWith("\r\n\r\nhello"))
                assertTrue(ask("auth.openai.com:443", key).endsWith("hello"))
                assertTrue("403" in ask("chatgpt.com:443", null))
                assertTrue("403" in ask("chatgpt.com:443", "d3Jvbmc="))
                assertTrue("403" in ask("chatgpt.com:80", key))
                assertTrue("403" in ask("notchatgpt.com:443", key))
                assertNull(tunnel.failure)
                assertTrue("502" in ask("down.openai.com:443", key))
                assertNotNull(tunnel.failure)
            }
        }
    }

    @Test
    fun wishesForWhatTheGuideAimsAt() {
        val target = Box(0.2f, 0.1f, 0.4f, 0.9f)
        val portrait = Advice(
            Instruction(Move.SHOOT), Shot.HALF_BODY, subject = target, target = target, posture = Posture.HAND_ON_HIP, tip = "Face the window",
        )
        val wish = wishFor(portrait)
        for (part in listOf("head to hips", "same people", "left third", "hand on hip", "Face the window")) {
            assertTrue(part, part in wish)
        }
        assertTrue("invented adult" in wishFor(portrait.copy(subject = null)))
        assertTrue("no people" in wishFor(Advice(Instruction(Move.SHOOT), Shot.VIEW)))
    }

    private companion object {
        const val MODELS = """{"data":[
            {"model":"gpt-9-sol","hidden":false,"supportedReasoningEfforts":[{"reasoningEffort":"low"}]},
            {"model":"gpt-8-luna","hidden":true},
            {"model":"gpt-9-luna","hidden":false,"supportedReasoningEfforts":[{"reasoningEffort":"low"}]}]}"""
    }
}
