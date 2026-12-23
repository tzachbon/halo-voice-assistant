package inc.`fun`.joyride

import android.content.Context
import android.content.SharedPreferences
import java.net.URI

/** The user's own OpenAI-compatible server. Off until the user turns it on. */
internal class ServerSettings(context: Context) {
    val store: SharedPreferences = context.getSharedPreferences("server", Context.MODE_PRIVATE)
    private val vault = Vault("halo.server")

    var enabled: Boolean
        get() = store.getBoolean("enabled", false) && address.isNotEmpty() && model.isNotEmpty()
        set(value) = store.edit().putBoolean("enabled", value).apply()
    val address get() = store.getString("address", null).orEmpty()
    val model get() = store.getString("model", null).orEmpty()
    val hasKey get() = store.contains("key")

    fun key(): String = store.getString("key", null)?.let(vault::open).orEmpty()

    /** A null [key] keeps the saved one, but never for another server. */
    fun save(address: String, model: String, key: String?) = store.edit().apply {
        val moved = host(address) != host(this@ServerSettings.address)
        putString("address", address)
        putString("model", model.trim())
        if (key != null) putString("key", vault.seal(key)) else if (moved) remove("key")
    }.apply()

    companion object {
        private fun host(address: String) = runCatching { URI(address).run { "$host:$port" } }.getOrNull()

        /** The base address, such as https://example.com/v1, or null. Only https keeps the key and the screen private. */
        fun clean(raw: String): String? {
            val text = raw.trim().trimEnd('/').removeSuffix("/chat/completions")
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            return text.takeIf { uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.userInfo == null && uri.query == null && uri.fragment == null }
        }
    }
}
