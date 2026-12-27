package io.github.jazztong.cocam.cloud

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * The way to OpenAI for a program that cannot look up addresses on Android by itself.
 * It passes the encrypted traffic on unread, and only for the program that was given its [url].
 */
class Tunnel(private val dial: (String) -> Socket = ::reach) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    private val open = ConcurrentHashMap.newKeySet<Socket>()

    // Any app on the phone can connect here, so it takes a password.
    private val password = ByteArray(24).also(SecureRandom()::nextBytes)
        .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private val expected = "Basic " + Base64.getEncoder().encodeToString("cocam:$password".encodeToByteArray())

    val url = "http://cocam:$password@127.0.0.1:${server.localPort}"

    /** Why OpenAI could not be reached the last time, null when it could. */
    @Volatile var failure: String? = null
        private set

    init {
        thread(isDaemon = true, name = "tunnel") {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                thread(isDaemon = true, name = "tunnel") { serve(client) }
            }
        }
    }

    private fun serve(client: Socket) {
        open += client
        var remote: Socket? = null
        try {
            client.soTimeout = 15_000
            val lines = head(client.getInputStream())
            val host = hostOf(lines)
            if (host == null) {
                client.answer("403 Forbidden")
                return
            }
            remote = try {
                dial(host).also { failure = null }
            } catch (e: IOException) {
                failure = "$host: $e"
                client.answer("502 Bad Gateway")
                return
            }
            open += remote
            client.soTimeout = 0
            client.answer("200 Connection established")
            val back = thread(isDaemon = true, name = "tunnel") { pass(remote, client) }
            pass(client, remote)
            back.join()
        } catch (_: IOException) {
            // Either side hung up.
        } finally {
            listOfNotNull(client, remote).forEach {
                open -= it
                it.close()
            }
        }
    }

    private fun hostOf(lines: List<String>): String? {
        val (method, target) = lines.firstOrNull()?.split(' ')?.takeIf { it.size == 3 } ?: return null
        val host = target.substringBeforeLast(':').lowercase()
        val allowed = lines.drop(1).any {
            it.substringBefore(':').equals("Proxy-Authorization", ignoreCase = true) &&
                it.substringAfter(':').trim() == expected
        }
        val known = HOSTS.any { host == it || host.endsWith(".$it") }
        return host.takeIf { method == "CONNECT" && target.endsWith(":443") && allowed && known }
    }

    private fun head(input: InputStream): List<String> {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0 || text.length > 8192) throw IOException("no request")
            text.append(next.toChar())
        }
        return text.trim().split("\r\n")
    }

    private fun Socket.answer(status: String) = getOutputStream().run {
        write("HTTP/1.1 $status\r\n\r\n".encodeToByteArray())
        flush()
    }

    private fun pass(from: Socket, to: Socket) = try {
        from.getInputStream().copyTo(to.getOutputStream())
        to.shutdownOutput()
    } catch (_: IOException) {
        // One side is gone, so the other has nothing to wait for.
        from.close()
        to.close()
    }

    override fun close() {
        server.close()
        open.forEach(Socket::close)
    }

    private companion object {
        val HOSTS = listOf("openai.com", "chatgpt.com")

        fun reach(host: String) = Socket().apply {
            try {
                connect(InetSocketAddress(host, 443), 15_000)
            } catch (e: IOException) {
                close()
                throw e
            }
        }
    }
}
