package io.github.jazztong.cocam.cloud

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

class Reply(val code: Int, val body: InputStream) {
    fun text() = body.use { it.readBytes().decodeToString() }
}

fun interface Http {
    /** Sends a GET without a body and a POST with one. */
    fun send(url: String, headers: Map<String, String>, body: String?): Reply
}

object Web : Http {
    override fun send(url: String, headers: Map<String, String>, body: String?): Reply {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.instanceFollowRedirects = false
        headers.forEach(connection::setRequestProperty)
        if (body != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.encodeToByteArray()) }
        }
        val code = connection.responseCode
        val stream = if (code < 400) connection.inputStream else connection.errorStream
        return Reply(code, stream ?: ByteArray(0).inputStream())
    }
}

internal fun formOf(vararg fields: Pair<String, String>) =
    fields.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }

internal fun fieldsOf(query: String): Map<String, String> =
    query.split('&').filter { '=' in it }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }
