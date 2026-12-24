package io.github.jazztong.cocam.cloud

import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** Keeps one text, encrypted, on this phone. */
interface Vault {
    fun read(): String?
    fun write(text: String)
}

enum class Problem { CANCELLED, SIGN_IN_FAILED, SIGNED_OUT, NOT_ELIGIBLE, LIMIT_REACHED, BUSY, BAD_ANSWER }

class CloudException(val problem: Problem, detail: String = "") : Exception("$problem $detail")

/** A sign-in waiting for the browser to come back. */
class PendingSignIn internal constructor(
    val url: String,
    internal val redirectUri: String,
    internal val clientId: String,
    internal val state: String,
    internal val nonce: String,
    internal val verifier: String,
)

/**
 * The user's own ChatGPT account, through "Sign in with ChatGPT" for open-source apps.
 * See https://developers.openai.com/siwc/token-sharing-open-source
 *
 * Calls block and must stay off the main thread. Errors never contain tokens.
 */
class Account(private val http: Http, private val vault: Vault, private val now: () -> Long = System::currentTimeMillis) {
    private val saved: JSONObject = try {
        JSONObject(vault.read() ?: "{}")
    } catch (_: JSONException) {
        JSONObject()
    }

    val connected: Boolean @Synchronized get() = saved.has("refresh_token")

    @Synchronized
    fun begin(redirectUri: String): PendingSignIn {
        // Names this installation, not the user, and has to stay the same between sign-ins.
        if (!saved.has("host")) {
            saved.put("host", "urn:uuid:${UUID.randomUUID()}")
            save()
        }
        val known = saved.optString("client_id").ifEmpty { null }
        val pending = PendingSignIn("", redirectUri, known ?: NEW_CLIENT, secret(), secret(), secret())
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(pending.verifier.encodeToByteArray()))
        val query = formOf(
            "client_id" to pending.clientId,
            "agent_name_hint" to "Co Cam",
            "ext_agent_host_id" to saved.getString("host"),
            "response_type" to "code",
            "redirect_uri" to redirectUri,
            "scope" to "openid profile email offline_access resource.invoke $USE_PLAN",
            "resource" to RESOURCE,
            "state" to pending.state,
            "nonce" to pending.nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to challenge,
        )
        return PendingSignIn(
            "$AUTH/authorize?$query", redirectUri, pending.clientId, pending.state, pending.nonce, pending.verifier,
        )
    }

    /** @param answer the query fields the browser came back with */
    @Synchronized
    fun finish(pending: PendingSignIn, answer: Map<String, String>) {
        if (answer["state"] != pending.state) throw CloudException(Problem.SIGN_IN_FAILED, "state")
        if (answer["error"] == "access_denied") throw CloudException(Problem.CANCELLED)
        val code = answer["code"] ?: throw CloudException(Problem.SIGN_IN_FAILED, answer["error"] ?: "no code")
        val issued = answer["client_id"]
        val clientId = when {
            pending.clientId == NEW_CLIENT -> issued
            issued == null || issued == pending.clientId -> pending.clientId
            else -> null
        } ?: throw CloudException(Problem.SIGN_IN_FAILED, "client")

        val reply = token(
            "grant_type" to "authorization_code",
            "client_id" to clientId,
            "code" to code,
            "code_verifier" to pending.verifier,
            "redirect_uri" to pending.redirectUri,
            "resource" to RESOURCE,
        )
        if (reply.code != 200) throw CloudException(Problem.SIGN_IN_FAILED, "token ${reply.code}")
        val tokens = JSONObject(reply.text())
        checkIdentity(tokens.optString("id_token"), clientId, pending.nonce)
        saved.put("client_id", clientId)
        val scopes = tokens.optString("scope").ifEmpty { answer["scope"].orEmpty() }
        if (USE_PLAN !in scopes.split(' ')) {
            save()
            throw CloudException(Problem.NOT_ELIGIBLE, "scope")
        }
        keep(tokens)
    }

    /** A token that is still good for the next request, renewed when needed. */
    @Synchronized
    fun accessToken(): String {
        if (!connected) throw CloudException(Problem.SIGNED_OUT)
        if (now() < saved.optLong("expires_at") - 60_000) return saved.getString("access_token")
        val reply = token(
            "grant_type" to "refresh_token",
            "refresh_token" to saved.getString("refresh_token"),
            "client_id" to saved.getString("client_id"),
            "resource" to RESOURCE,
        )
        if (reply.code >= 500 || reply.code == 429) throw CloudException(Problem.BUSY, "refresh ${reply.code}")
        if (reply.code != 200) {
            forget()
            throw CloudException(Problem.SIGNED_OUT, "refresh ${reply.code}")
        }
        keep(JSONObject(reply.text()))
        return saved.getString("access_token")
    }

    /** Forgets the tokens here even when OpenAI cannot be told. */
    fun signOut() {
        val body = synchronized(this) {
            if (!connected) return
            formOf(
                "token" to saved.getString("refresh_token"),
                "token_type_hint" to "refresh_token",
                "client_id" to saved.getString("client_id"),
            ).also { forget() }
        }
        http.send("$AUTH/oauth/revoke", FORM, body).body.close()
    }

    private fun token(vararg fields: Pair<String, String>) = http.send("$AUTH/oauth/token", FORM, formOf(*fields))

    /** The token comes straight from OpenAI over TLS, so its claims are checked and not its signature. */
    private fun checkIdentity(token: String, clientId: String, nonce: String) {
        val claims = try {
            JSONObject(Base64.getUrlDecoder().decode(token.split('.')[1]).decodeToString())
        } catch (_: RuntimeException) {
            throw CloudException(Problem.SIGN_IN_FAILED, "identity")
        }
        val audience = claims.optJSONArray("aud")?.let { all -> List(all.length()) { all.optString(it) } }
            ?: listOf(claims.optString("aud"))
        val good = claims.optString("iss") == ISSUER && clientId in audience &&
            claims.optString("nonce") == nonce && claims.optLong("exp") * 1000 > now()
        if (!good) throw CloudException(Problem.SIGN_IN_FAILED, "identity")
    }

    private fun keep(tokens: JSONObject) {
        saved.put("access_token", tokens.getString("access_token"))
        saved.put("expires_at", now() + tokens.optLong("expires_in", 3600) * 1000)
        // Refresh tokens are used once; the next one arrives with the answer.
        tokens.optString("refresh_token").ifEmpty { null }?.let { saved.put("refresh_token", it) }
        save()
    }

    private fun forget() {
        listOf("access_token", "refresh_token", "expires_at").forEach(saved::remove)
        save()
    }

    private fun save() = vault.write(saved.toString())

    private fun secret() = encode(ByteArray(32).also(SecureRandom()::nextBytes))

    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private companion object {
        const val ISSUER = "https://auth.openai.com"
        const val AUTH = "$ISSUER/api/accounts"
        const val RESOURCE = "https://api.openai.com/v1"
        const val NEW_CLIENT = "dynamic_agent_client"
        const val USE_PLAN = "chatgpt.tokens.use.direct"
        val FORM = mapOf("Content-Type" to "application/x-www-form-urlencoded")
    }
}
