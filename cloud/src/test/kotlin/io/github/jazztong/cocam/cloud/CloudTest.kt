package io.github.jazztong.cocam.cloud

import io.github.jazztong.cocam.coach.Placement
import io.github.jazztong.cocam.coach.Posture
import io.github.jazztong.cocam.coach.Scene
import io.github.jazztong.cocam.coach.Shot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Socket
import java.util.Base64
import kotlin.concurrent.thread

class CloudTest {
    private class Memory : Vault {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) {
            this.text = text
        }
    }

    /** Stands in for OpenAI. */
    private class Server : Http {
        var nonce = ""
        var scope = "openid chatgpt.tokens.use.direct"
        var refresh = 200
        var answer = 200 to ""
        var withdrawn = ""
        val calls = mutableListOf<Triple<String, Map<String, String>, String?>>()

        override fun send(url: String, headers: Map<String, String>, body: String?): Reply {
            calls += Triple(url, headers, body)
            val fields = fieldsOf(body.orEmpty())
            val (code, text) = when {
                url.endsWith("/oauth/token") && fields["grant_type"] == "refresh_token" ->
                    refresh to """{"access_token":"second","refresh_token":"r2","expires_in":3600}"""
                url.endsWith("/oauth/token") -> {
                    val claims = """{"iss":"https://auth.openai.com","aud":["oaiapp_1"],"nonce":"$nonce","exp":9999999999}"""
                    val id = "x." + Base64.getUrlEncoder().withoutPadding().encodeToString(claims.encodeToByteArray()) + ".x"
                    200 to """{"access_token":"first","refresh_token":"r1","expires_in":3600,"scope":"$scope","id_token":"$id"}"""
                }
                url.endsWith("/models") ->
                    200 to """{"models":[{"slug":"hidden","visibility":"hide"},{"slug":"seen","visibility":"list"},{"slug":"new-luna","visibility":"list"}]}"""
                url.endsWith("/responses") && JSONObject(body!!).getString("model") == withdrawn -> 400 to "{}"
                url.endsWith("/responses") -> answer
                else -> 200 to ""
            }
            return Reply(code, text.byteInputStream())
        }
    }

    private val server = Server()
    private val vault = Memory()
    private var time = 1_000_000L
    private val account = Account(server, vault) { time }

    private fun signIn(client: String? = "oaiapp_1") {
        val pending = account.begin("http://127.0.0.1:1455/auth/callback")
        server.nonce = pending.nonce
        account.finish(pending, mapOf("state" to pending.state, "code" to "c") + if (client != null) mapOf("client_id" to client) else emptyMap())
    }

    private fun assertProblem(problem: Problem, action: () -> Unit) {
        try {
            action()
        } catch (e: CloudException) {
            assertEquals(problem, e.problem)
            return
        }
        fail("expected $problem")
    }

    @Test fun `signs in and remembers`() {
        val first = fieldsOf(account.begin("http://127.0.0.1:1455/auth/callback").url.substringAfter('?'))
        assertEquals("dynamic_agent_client", first["client_id"])
        signIn()
        assertTrue(Account(server, vault).connected)
        assertEquals("first", account.accessToken())

        val again = fieldsOf(account.begin("http://127.0.0.1:1455/auth/callback").url.substringAfter('?'))
        assertEquals("oaiapp_1", again["client_id"])
        assertEquals("same phone", first["ext_agent_host_id"], again["ext_agent_host_id"])
        signIn(client = null)
    }

    @Test fun `refuses answers that do not belong to the sign-in`() {
        val pending = account.begin("http://127.0.0.1:1455/auth/callback")
        assertProblem(Problem.SIGN_IN_FAILED) { account.finish(pending, mapOf("state" to "other", "code" to "c")) }
        server.nonce = "other"
        assertProblem(Problem.SIGN_IN_FAILED) {
            account.finish(pending, mapOf("state" to pending.state, "code" to "c", "client_id" to "oaiapp_1"))
        }
        assertProblem(Problem.CANCELLED) {
            account.finish(pending, mapOf("state" to pending.state, "error" to "access_denied"))
        }
        assertFalse(account.connected)
    }

    @Test fun `a plan that cannot be used does not connect`() {
        server.scope = "openid"
        assertProblem(Problem.NOT_ELIGIBLE) { signIn() }
        assertFalse(account.connected)
    }

    @Test fun `renews the token, and signs out only when that is refused`() {
        signIn()
        time += 3_600_000
        server.refresh = 503
        assertProblem(Problem.BUSY) { account.accessToken() }
        assertTrue(account.connected)
        server.refresh = 200
        assertEquals("second", account.accessToken())
        time += 3_600_000
        server.refresh = 400
        assertProblem(Problem.SIGNED_OUT) { account.accessToken() }
        assertEquals("the new refresh token", "r2", fieldsOf(server.calls.last().third!!)["refresh_token"])
        assertFalse(account.connected)
    }

    @Test fun `signing out revokes and forgets`() {
        signIn()
        account.signOut()
        assertTrue(server.calls.last().first.endsWith("/oauth/revoke"))
        assertFalse("first" in vault.text!! || "r1" in vault.text!!)
    }

    @Test fun `plans a view without people`() {
        val plan = Adviser.read("""{"scene":"SCENERY","shot":"VIEW","stand":"right","sight":0.5,"tip":"Wait for the boat"}""")
        assertEquals(Shot.VIEW, plan.shot)
        assertEquals(0.5f, plan.sightX!!, 0f)
        assertEquals(2f / 3, plan.sideX, 0.01f)
        assertEquals(null, Adviser.read("""{"shot":"VIEW","sight":"left"}""").sightX)
    }

    @Test fun `can leave someone as they are`() {
        val plan = Adviser.read("""{"scene":"INDOOR","shot":"UPPER_BODY","poses":[]}""")
        assertTrue(plan.natural && plan.shot == Shot.UPPER_BODY)
        assertFalse(Adviser.read("""{"scene":"INDOOR","poses":["ARMS_CROSSED"]}""").natural)
    }

    @Test fun `plans the shot from the picture`() {
        signIn()
        val text = """Here: {"scene":"CITY","shot":"SCENIC","stand":"right","poses":["ANKLES_CROSSED","FLYING"],"tip":"Use the\n railing"}"""
        server.answer = 200 to text.chunked(20).joinToString("") {
            "event: x\ndata: " + JSONObject().put("type", "response.output_text.delta").put("delta", it) + "\n\n"
        } + "data: {\"type\":\"response.completed\"}\n\n"
        val plan = Adviser(server, account).plan(byteArrayOf(1, 2, 3))
        assertEquals(Scene.CITY, plan.scene)
        assertEquals(Shot.SCENIC, plan.shot)
        assertEquals(Placement.THIRDS, plan.placement)
        assertEquals(2f / 3, plan.sideX, 0.01f)
        assertEquals(listOf(Posture.ANKLES_CROSSED), plan.postures)
        assertEquals("Use the railing", plan.tip)

        val (_, headers, body) = server.calls.last()
        assertEquals("Bearer first", headers["Authorization"])
        val sent = JSONObject(body!!)
        assertEquals("the quick one", "new-luna", sent.getString("model"))
        assertFalse(sent.getBoolean("store"))
        assertTrue(sent.getBoolean("stream"))
    }

    @Test fun `goes on with another model when one is withdrawn`() {
        signIn()
        server.withdrawn = "new-luna"
        server.answer = 200 to "data: {\"type\":\"response.output_text.delta\",\"delta\":\"{}\"}\n\ndata: {\"type\":\"response.completed\"}\n\n"
        assertEquals(Scene.PLAIN, Adviser(server, account).plan(byteArrayOf()).scene)
        assertEquals("seen", JSONObject(server.calls.last().third!!).getString("model"))
    }

    @Test fun `odd answers fall back or fail cleanly`() {
        val plan = Adviser.read("{}")
        assertEquals(Scene.PLAIN, plan.scene)
        assertNull(plan.tip)
        assertProblem(Problem.BAD_ANSWER) { Adviser.read("I cannot help") }
        assertProblem(Problem.BAD_ANSWER) { Adviser.read("{oops") }
    }

    @Test fun `explains refusals`() {
        signIn()
        val adviser = Adviser(server, account)
        server.answer = 429 to """{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}"""
        assertProblem(Problem.LIMIT_REACHED) { adviser.plan(byteArrayOf()) }
        server.answer = 200 to "data: {\"type\":\"response.failed\"}\n\n"
        assertProblem(Problem.BUSY) { adviser.plan(byteArrayOf()) }
        assertTrue("still connected", account.connected)
    }

    @Test fun `only the right visitor completes the wait`() {
        val pending = account.begin("http://127.0.0.1/auth/callback")
        Loopback("Done").use { loopback ->
            fun visit(path: String): String = Socket("127.0.0.1", loopback.redirectUri.substringAfterLast(':').substringBefore('/').toInt()).use {
                it.getOutputStream().write("GET $path HTTP/1.1\r\n\r\n".encodeToByteArray())
                it.getInputStream().bufferedReader().readText()
            }
            var answer: Map<String, String>? = null
            val waiting = thread { answer = loopback.await(pending) }
            assertTrue(visit("/favicon.ico").startsWith("HTTP/1.1 404"))
            assertTrue(visit("/auth/callback?state=wrong&code=x").startsWith("HTTP/1.1 404"))
            assertTrue(visit("/auth/callback?state=${pending.state}&code=a%2Fb").endsWith("Done"))
            waiting.join(5_000)
            assertEquals("a/b", answer!!["code"])
        }
    }
}
