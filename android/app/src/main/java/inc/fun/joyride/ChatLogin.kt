package inc.`fun`.joyride

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.net.*
import java.security.*
import javax.net.ssl.HttpsURLConnection

/** Public-client PKCE. Only the system browser sees the login page. */
class ChatLogin(context: Context) {
    companion object {
        // Finish before Android's three-minute shortService limit, including the last socket read.
        private const val CALLBACK_TIMEOUT_MS = 170_000L
        const val RETURN_SCHEME = "dev.tzach.joyride.signin"
        // One refresh at a time, because each one replaces the token that the next one needs.
        private val renewing = Any()
        // Never held during a request, so signing out does not wait.
        private val writing = Any()
        // Goes up with every sign-out, so a sign-in that began before one can't undo it.
        private var signOuts = 0
    }

    private val returnMessage = context.getString(R.string.return_to_finish)
    private val declinedMessage = context.getString(R.string.login_cancelled)
    private val store = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val client = "app_EMoamEEZ73f0CkXaXp7hrann"
    private val issuer = "https://auth.openai.com"
    private val callback = "http://127.0.0.1:1455/auth/callback"
    private val vault = Vault("joyride.login")
    // A sign-in changes the audience of queued shares. A token refresh does not.
    internal val destination get() = "account:" + store.getString("generation", "")
    val signedIn get() = store.contains("session")

    fun signOut() = synchronized(writing) {
        signOuts++
        store.edit().clear().apply()
        vault.clear()
    }

    private fun encode(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })

    suspend fun login(
        switching: Boolean = false,
        openBrowser: suspend (Uri, cancel: () -> Unit) -> Boolean,
        awaitReturn: suspend () -> Unit
    ) {
        val began = synchronized(writing) { signOuts }
        val state = random()
        val verifier = random()
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val query = mapOf("response_type" to "code", "client_id" to client, "redirect_uri" to callback,
            "scope" to "openid profile email offline_access", "state" to state,
            "code_challenge" to challenge, "code_challenge_method" to "S256",
            "id_token_add_organizations" to "true", "codex_cli_simplified_flow" to "true",
            "originator" to "skydroid")
        val url = Uri.parse("$issuer/oauth/authorize").buildUpon()
        if (switching) {
            url.appendQueryParameter("prompt", "select_account")
            // Let the browser offer another workspace even with the same email.
            runCatching { ChatCredentials.stored(readSession()).accountId }.getOrNull()?.let {
                url.appendQueryParameter("current_workspace_id", it)
            }
        }
        query.forEach { (k,v) -> url.appendQueryParameter(k,v) }
        val code = receiveCode(url.build(), state, openBrowser)
        // Android can block DNS for the whole time the browser is in front.
        // Close the listener first and hold the one-time code only in memory.
        awaitReturn()
        exchange(mapOf("grant_type" to "authorization_code", "code" to code,
            "redirect_uri" to callback, "code_verifier" to verifier), began = began)
    }

    private suspend fun receiveCode(
        url: Uri, state: String, openBrowser: suspend (Uri, cancel: () -> Unit) -> Boolean
    ): String {
        ServerSocket().use { server ->
            server.reuseAddress = true
            server.bind(InetSocketAddress("127.0.0.1", 1455))
            val autoReturn = openBrowser(url, server::close)
            val until = android.os.SystemClock.elapsedRealtime() + CALLBACK_TIMEOUT_MS
            while (android.os.SystemClock.elapsedRealtime() < until) {
                val connection = try {
                    server.soTimeout = (until - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1).toInt()
                    server.accept()
                } catch (failure: SocketException) {
                    if (server.isClosed) throw Denied()
                    throw failure
                }
                connection.use client@{ socket ->
                    socket.soTimeout = 3000
                    // A slow connection must not keep the browser out.
                    val end = minOf(until, android.os.SystemClock.elapsedRealtime() + 3000)
                    val line = runCatching {
                        val input = socket.getInputStream().buffered()
                        buildString {
                            while (length < 16384 && android.os.SystemClock.elapsedRealtime() < end) {
                                val c = input.read()
                                if (c < 0 || c == 10) break
                                append(c.toChar())
                            }
                        }
                    }.getOrNull() ?: return@client
                    if (!line.startsWith("GET /auth/callback?")) return@client
                    val uri = Uri.parse(line.split(" ")[1])
                    if (uri.getQueryParameter("state") != state) return@client
                    val code = uri.getQueryParameter("code")?.takeIf {
                        it.isNotBlank() && uri.getQueryParameter("error") == null
                    }
                    val body = (if (code != null) returnMessage else declinedMessage).toByteArray(Charsets.UTF_8)
                    runCatching {
                        val output = socket.getOutputStream()
                        // The Auth Tab consumes this fixed redirect only to close itself.
                        // Never forward the callback parameters to another URI.
                        val status = if (autoReturn) "302 Found\r\nLocation: $RETURN_SCHEME://complete" else "200 OK"
                        output.write(("HTTP/1.1 $status\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n" +
                            "Content-Type: text/plain; charset=utf-8\r\nConnection: close\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray())
                        output.write(body)
                    }
                    return code ?: throw Denied()
                }
            }
            throw SocketTimeoutException("Sign-in expired")
        }
    }

    class Denied : Exception()
    class ExchangeFailed(val status: Int) : Exception()

    private fun readSession(): JSONObject {
        return JSONObject(vault.open(store.getString("session", "").orEmpty()))
    }

    internal fun access(refresh: Boolean): ChatCredentials {
        val before = store.getString("session", "").orEmpty()
        synchronized(renewing) {
            val sealed = store.getString("session", "").orEmpty()
            val auth = JSONObject(vault.open(sealed))
            val credentials = ChatCredentials.stored(auth)
            // Someone else may just have renewed it.
            if ((!refresh || sealed != before) && auth.getLong("expires") > System.currentTimeMillis() + 60_000) return credentials
            return exchange(mapOf("grant_type" to "refresh_token", "refresh_token" to auth.getString("refresh_token")), credentials, sealed)
        }
    }

    private fun exchange(fields: Map<String, String>, refreshing: ChatCredentials? = null, replacing: String? = null, began: Int? = null): ChatCredentials {
        val request = URL("$issuer/oauth/token").openConnection() as HttpsURLConnection
        try {
            request.instanceFollowRedirects = false
            request.connectTimeout = 10000
            request.readTimeout = 15000
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type","application/x-www-form-urlencoded")
            val body = (fields + ("client_id" to client)).entries.joinToString("&") { (k,v) -> "$k=${Uri.encode(v)}" }
            request.outputStream.use { it.write(body.toByteArray()) }
            val status = request.responseCode
            if (status != 200) throw ExchangeFailed(status)
            val result = request.inputStream.use { JSONObject(String(it.readNBytes(131072))) }
            val access = ChatCredentials.exchanged(result, refreshing)
            val auth = JSONObject().put("access_token", access.token)
                .put("account_id", access.accountId)
                .put("refresh_token", result.optString("refresh_token").ifEmpty { fields["refresh_token"] })
                .put("expires", System.currentTimeMillis() + result.optLong("expires_in", 3600) * 1000)
            synchronized(writing) {
                // The user signed out or switched accounts meanwhile, and a late answer must not undo that.
                if (began != null && began != signOuts) throw Denied()
                if (replacing != null && store.getString("session", "") != replacing) throw ExchangeFailed(401)
                check(store.edit().putString("session", vault.seal(auth.toString())).apply {
                    if (refreshing == null) putString("generation", java.util.UUID.randomUUID().toString())
                }.commit())
            }
            return access
        } finally { request.disconnect() }
    }
}
