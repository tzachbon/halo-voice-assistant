package inc.`fun`.joyride

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** One of the user's own OpenAI-compatible servers. */
internal class ServerSettings(context: Context, name: String = ANSWERS) {
    val store: SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val vault = Vault("halo.$name")

    /** Whether it can be asked, also when it only answers questions. */
    val ready get() = address.isNotEmpty() && model.isNotEmpty()
    /** Whether it sees the screen, or reads aloud. Off until the user turns it on. */
    var enabled: Boolean
        get() = store.getBoolean("enabled", false) && ready
        set(value) = store.edit().putBoolean("enabled", value).apply()
    val address get() = store.getString("address", null).orEmpty()
    val model get() = store.getString("model", null).orEmpty()
    /** Only for a server that speaks. */
    val voice get() = store.getString("voice", null).orEmpty()
    val hasKey get() = store.contains("key")

    val destination get() = "server:" + store.getString("generation", "")
    fun key(saved: Map<String, *> = store.all): String = (saved["key"] as? String)?.let(vault::open).orEmpty()

    /** A null [key] keeps the saved one, but never for another server. */
    fun save(address: String, model: String, key: String?, voice: String = "") = store.edit().apply {
        val moved = host(address) != host(this@ServerSettings.address)
        putString("generation", java.util.UUID.randomUUID().toString())
        putString("address", address)
        putString("model", model.trim())
        putString("voice", voice.trim())
        if (key != null) putString("key", vault.seal(key)) else if (moved) remove("key")
    }.apply()

    /** The key to use for [address]: the one just typed, or the saved one if it belongs to that server. */
    fun keyFor(address: String, typed: String) = typed.ifEmpty { if (host(address) == host(this.address)) key() else "" }

    companion object {
        /** The names of the models that a server offers. Blocks, and throws when it can't be reached or refuses. */
        fun models(address: String, key: String): List<String> {
            val request = URL("$address/models").openConnection() as HttpsURLConnection
            try {
                // A redirect could carry the key to another host.
                request.instanceFollowRedirects = false
                request.connectTimeout = 8_000
                request.readTimeout = 8_000
                if (key.isNotEmpty()) request.setRequestProperty("Authorization", "Bearer $key")
                if (request.responseCode != 200) throw IOException("HTTP ${request.responseCode}")
                return names(String(request.inputStream.use { it.readNBytes(1_048_576) }))
            } finally { request.disconnect() }
        }

        fun names(list: String): List<String> = JSONObject(list).getJSONArray("data").let { all ->
            List(all.length()) { all.getJSONObject(it).optString("id") }.filter(String::isNotEmpty).distinct().sorted()
        }

        const val ANSWERS = "server"
        const val SPEECH = "voice_server"

        private fun host(address: String) = runCatching { URI(address).run { "$host:$port" } }.getOrNull()

        /** The base address, such as https://example.com/v1, or null. Only https keeps the key and the screen private. */
        fun clean(raw: String): String? {
            val text = raw.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/audio/speech")
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            return text.takeIf { uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.userInfo == null && uri.query == null && uri.fragment == null }
        }
    }
}
