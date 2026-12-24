package io.github.jazztong.cocam.cloud

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/** Waits on this phone only for the browser to come back from signing in. */
class Loopback(private val page: String) : Closeable {
    private val server = open()
    val redirectUri = "http://127.0.0.1:${server.localPort}$PATH"

    /** Blocks until the sign-in with this state answers. Closing makes it throw. */
    fun await(pending: PendingSignIn): Map<String, String> {
        while (true) {
            val answer = try {
                server.accept().use { answer(it, pending) }
            } catch (e: IOException) {
                if (server.isClosed) throw e
                null
            }
            if (answer != null) return answer
        }
    }

    private fun answer(socket: Socket, pending: PendingSignIn): Map<String, String>? {
        socket.soTimeout = 5_000
        val target = socket.getInputStream().bufferedReader().readLine().orEmpty().split(' ').getOrNull(1).orEmpty()
        val fields = fieldsOf(target.substringAfter('?', ""))
        // Any app on the phone can connect here, so only the expected answer counts.
        val ours = target.substringBefore('?') == PATH && fields["state"] == pending.state
        val body = (if (ours) page else "Not found").encodeToByteArray()
        val head = "HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\n" +
            "Content-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply { write(head.encodeToByteArray() + body); flush() }
        return fields.takeIf { ours }
    }

    override fun close() = server.close()

    private companion object {
        const val PATH = "/auth/callback"

        fun open(): ServerSocket {
            val here = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            return try {
                ServerSocket(1455, 5, here)
            } catch (_: IOException) {
                ServerSocket(0, 5, here)
            }
        }
    }
}
