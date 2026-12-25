package inc.`fun`.joyride.skydive

import android.content.Context
import android.icu.util.ULocale
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.util.Log
import java.lang.Character.UnicodeScript
import java.util.Locale

internal fun Context.online(): Boolean {
    val networks = getSystemService(ConnectivityManager::class.java) ?: return false
    return networks.getNetworkCapabilities(networks.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

internal data class VoiceOption(val name: String, val language: String, val region: String, val quality: Int,
    val online: Boolean, val installed: Boolean = true)

/** The likeliest language of a text. */
internal data class Guess(val language: String, val confidence: Float)

internal object Voices {
    private const val SURE = 0.7f
    private const val ENOUGH_LETTERS = 12

    // Some engines, such as Samsung's, report "eng" and "USA" instead of "en" and "US".
    private val languages by lazy { Locale.getISOLanguages().filter { it.length == 2 }
        .associateBy { runCatching { Locale.forLanguageTag(it).isO3Language }.getOrNull() } }
    private val regions by lazy { Locale.getISOCountries()
        .associateBy { runCatching { Locale.Builder().setRegion(it).build().isO3Country }.getOrNull() } }

    /** One code per language. Java still uses the old code for some of them. */
    fun language(code: String): String {
        val lower = code.lowercase()
        return when (val short = if (lower.length == 3) languages[lower] ?: lower else lower) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> short
        }
    }

    /** Null when [code] is not a language. */
    fun known(code: String) = language(code).takeIf { it in languages.values || it in listOf("he", "id", "yi") }

    fun region(code: String) = code.uppercase().let { if (it.length == 3) regions[it] ?: it else it }

    /** Installed voices for [language], best first. Earlier [regions] are preferred. Online voices sound more natural at the same quality. */
    fun ranked(voices: Collection<VoiceOption>, language: String, regions: List<String>) =
        voices.filter { it.installed && it.language == language }.sortedWith(
            compareByDescending<VoiceOption> { it.quality }
                .thenBy { voice -> regions.indexOf(voice.region).let { if (it < 0) regions.size else it } }
                .thenByDescending { it.online }.thenBy { it.name })

    /** Whether the user chose a voice on the phone. It still counts when that voice is gone or fails. */
    fun localOnly(voices: Collection<VoiceOption>, saved: String?) = saved != null && voices.none { it.name == saved && it.online }

    /** Voices that can speak now: the [saved] one, then the best. Someone who chose a voice on the phone gets no online one in that language. */
    fun usable(voices: Collection<VoiceOption>, language: String, regions: List<String>, saved: String?, online: Boolean) =
        ranked(voices, language, regions).let { all ->
            all.filter { !it.online || online && !localOnly(voices, saved) }.sortedByDescending { it.name == saved }
        }

    /** The language of what the user said, when its letters show a change between Halo's own two. One short word, such as "OK", proves nothing. */
    fun spoken(last: String, text: String) = when {
        script(text) == UnicodeScript.HEBREW -> "he".takeIf { it != last }
        last == "he" && script(text) == UnicodeScript.LATIN && (text.count(Char::isLetter) >= ENOUGH_LETTERS || text.trim().contains(' ')) -> "en"
        else -> null
    }

    /**
     * The language to write down what was just heard: English or Hebrew, the two that the voice on the phone knows. [found] is a small model's guess.
     * It knows English well, but takes short Hebrew for Arabic, Greek and others, so those mean Hebrew for someone who uses it. [own] says that the phone is set to it as well.
     */
    fun heard(found: String, last: String, own: Boolean) = when (val language = language(found)) {
        "en", "he" -> language
        else -> if (own || last == "he") "he" else "en"
    }

    /** The language to read [text] in, given the [last] one. */
    fun next(last: String, text: String, guess: Guess?): String {
        val script = script(text)
        val own = Locale.forLanguageTag(last).let { script(it.getDisplayLanguage(it)) }
        // Hebrew letters are proof enough on phones that cannot detect languages.
        val language = guess?.takeIf { it.confidence >= SURE && it.language !in listOf("", "und") }?.language
            ?: return if (script == UnicodeScript.HEBREW && script != own) "he" else last
        if (text.count(Char::isLetter) >= ENOUGH_LETTERS) return language
        // "OK" fits any language, but an English voice cannot read even one Hebrew word.
        return if (script == null || script == UnicodeScript.LATIN || script == own) last else language
    }

    private fun script(text: String) = text.filter(Char::isLetter).groupingBy { UnicodeScript.of(it.code) }
        .eachCount().maxByOrNull { it.value }?.key

    /** Empty when the engine cannot list its voices. */
    fun of(engine: TextToSpeech): Map<VoiceOption, Voice> = try {
        engine.voices.orEmpty().associateBy {
            VoiceOption(it.name, language(it.locale.language), region(it.locale.country), it.quality,
                it.isNetworkConnectionRequired,
                it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true)
        }
    } catch (e: RuntimeException) {
        Log.w("Joyride", "Could not list voices: " + e.javaClass.simpleName)
        emptyMap()
    }
}

/** The voice the user chose for each language, and the language of the last conversation. */
internal class VoiceSettings(context: Context) {
    private val store = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
    val phoneLanguage get() = Voices.language(Locale.getDefault().language)

    /** The phone's region, then the usual one, so English on a phone in Israel is not read by a random accent. */
    fun regions(language: String) = listOf(Voices.region(Locale.getDefault().country),
        ULocale.addLikelySubtags(ULocale(language)).country)

    var language: String
        get() = store.getString("language", null) ?: phoneLanguage
        set(value) = store.edit().putString("language", value).apply()

    fun voice(language: String): String? = store.getString("voice_$language", null)

    /** Null goes back to the best voice. */
    fun save(language: String, voice: String?) = store.edit().putString("voice_$language", voice).apply()
}
