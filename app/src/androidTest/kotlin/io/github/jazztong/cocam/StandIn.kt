package io.github.jazztong.cocam

import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.security.KeyStore
import java.security.cert.Certificate
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread

/**
 * Plays OpenAI for the real Codex program, so that a test needs no account.
 *
 * @param keys a certificate for OpenAI's names that only the test trusts
 */
class StandIn(keys: InputStream, private val picture: ByteArray) : Closeable {
    var plan = "plus"
    var overLimit = false

    /** Models that OpenAI lists but does not let this account use. */
    var refused = emptySet<String>()

    /** The models that Codex asked. */
    val models = CopyOnWriteArrayList<String>()

    /** The paths that Codex asked for. */
    val asked = CopyOnWriteArrayList<String>()

    val certificate: Certificate
    private val server = KeyStore.getInstance("PKCS12").run {
        load(keys, PASSWORD)
        certificate = getCertificateChain("stand-in").last()
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        managers.init(this, PASSWORD)
        SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
            .serverSocketFactory.createServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    }

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                thread(isDaemon = true) {
                    try {
                        client.use(::serve)
                    } catch (_: IOException) {
                        // Codex hung up.
                    }
                }
            }
        }
    }

    fun dial(): Socket = Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), server.localPort)

    /** What a browser does once the user agreed on the sign-in page. */
    fun agree(page: String) {
        val fields = page.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val back = URLDecoder.decode(fields.getValue("redirect_uri"), "UTF-8")
        val next = visit("$back?code=yes&state=${fields["state"]}").lineSequence()
            .first { it.startsWith("location:", ignoreCase = true) }
        // Codex counts the sign-in once its last page was shown.
        visit(next.substringAfter(':').trim())
    }

    private fun visit(address: String): String {
        val url = URI(address)
        return Socket(url.host, url.port).use {
            val request = "GET ${url.rawPath}?${url.rawQuery} HTTP/1.1\r\nHost: ${url.host}\r\nConnection: close\r\n\r\n"
            it.getOutputStream().write(request.encodeToByteArray())
            it.getInputStream().readBytes().decodeToString()
        }
    }

    private fun serve(client: Socket) {
        val input = client.getInputStream().buffered()
        val head = generateSequence { input.line() }.takeWhile(String::isNotEmpty).toList()
        if (head.isEmpty()) return
        val fields = head.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = when {
            fields["transfer-encoding"] == "chunked" -> buildString {
                while (true) {
                    val size = input.line().toInt(16)
                    append(input.take(size).decodeToString())
                    input.line()
                    if (size == 0) break
                }
            }
            else -> input.take(fields["content-length"]?.toInt() ?: 0).decodeToString()
        }
        val path = head.first().split(' ')[1].substringBefore('?')
        asked += path
        val (status, answer) = answer(path, fields, body)
        val type = if (answer.startsWith("event:")) "text/event-stream" else "application/json"
        client.getOutputStream().run {
            write(
                "HTTP/1.1 $status -\r\nContent-Type: $type\r\nContent-Length: ${answer.length}\r\nConnection: close\r\n\r\n$answer"
                    .encodeToByteArray(),
            )
            flush()
        }
    }

    private fun answer(path: String, fields: Map<String, String>, body: String): Pair<Int, String> = when {
        "upgrade" in fields -> 426 to "{}"
        path == "/oauth/token" -> 200 to JSONObject().put("id_token", token()).put("access_token", token())
            .put("refresh_token", "again").put("expires_in", 36_000).toString()
        path.endsWith("/accounts/check") -> {
            val account = JSONObject().put("id", "account").put("workspace_backend_origin", "https://chatgpt.com")
                .put("account_routing_override", "NO_CONSTRAINT")
            200 to JSONObject().put("accounts", JSONArray().put(account)).toString()
        }
        path.endsWith("/responses") && overLimit -> 429 to JSONObject()
            .put("error", JSONObject().put("type", "usage_limit_reached").put("message", "limit")).toString()
        path.endsWith("/responses") -> {
            val model = JSONObject(body).getString("model")
            models += model
            when {
                model in refused -> 400 to JSONObject().put(
                    "error", JSONObject().put("code", "model_not_found").put("message", "The '$model' model is not supported"),
                ).toString()
                // A model can only call what it was offered.
                !offersPictures(JSONObject(body)) -> 400 to JSONObject().put("detail", "No tool for pictures").toString()
                else -> 200 to answer(done = "function_call_output" in body)
            }
        }
        "/images/" in path -> 200 to JSONObject().put("created", 1).put(
            "data", JSONArray().put(JSONObject().put("b64_json", Base64.getEncoder().encodeToString(picture))),
        ).toString()
        else -> 404 to "{}"
    }

    private fun offersPictures(request: JSONObject): Boolean {
        val input = request.getJSONArray("input")
        val holders = (0 until input.length()).map(input::getJSONObject) + request
        return holders.mapNotNull { it.optJSONArray("tools") }.any { tools ->
            (0 until tools.length()).map(tools::getJSONObject).any { it.optString("name") == "image_gen" }
        }
    }

    /** The model first calls the tool that makes the picture, then says that it is done. */
    private fun answer(done: Boolean): String {
        val item = if (done) {
            val text = JSONObject().put("type", "output_text").put("text", "done")
            JSONObject().put("type", "message").put("role", "assistant").put("id", "words").put("content", JSONArray().put(text))
        } else {
            JSONObject().put("type", "function_call").put("call_id", "call").put("namespace", "image_gen")
                .put("name", "imagegen").put("arguments", """{"prompt":"a photo","num_last_images_to_include":1}""")
        }
        val usage = JSONObject().put("input_tokens", 0).put("output_tokens", 0).put("total_tokens", 0)
        return listOf(
            JSONObject().put("type", "response.created").put("response", JSONObject().put("id", "answer")),
            JSONObject().put("type", "response.output_item.done").put("item", item),
            JSONObject().put("type", "response.completed").put("response", JSONObject().put("id", "answer").put("usage", usage)),
        ).joinToString("") { "event: ${it.getString("type")}\ndata: $it\n\n" }
    }

    private fun token(): String {
        val who = JSONObject().put("chatgpt_plan_type", plan).put("chatgpt_user_id", "user").put("chatgpt_account_id", "account")
        val claims = JSONObject().put("email", "test@example.com").put("exp", System.currentTimeMillis() / 1000 + 36_000)
            .put("https://api.openai.com/auth", who)
        return listOf("""{"alg":"none"}""", claims.toString(), "unsigned")
            .joinToString(".") { Base64.getUrlEncoder().withoutPadding().encodeToString(it.encodeToByteArray()) }
    }

    private fun InputStream.line(): String {
        val text = StringBuilder()
        while (true) {
            val next = read()
            if (next < 0 || next == '\n'.code) return text.trimEnd('\r').toString()
            text.append(next.toChar())
        }
    }

    private fun InputStream.take(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var filled = 0
        while (filled < size) {
            val count = read(bytes, filled, size - filled)
            if (count < 0) throw IOException("cut off")
            filled += count
        }
        return bytes
    }

    override fun close() = server.close()

    private companion object {
        val PASSWORD = "stand-in".toCharArray()
    }
}
