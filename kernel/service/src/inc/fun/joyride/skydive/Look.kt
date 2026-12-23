package inc.`fun`.joyride.skydive

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.view.View
import inc.`fun`.joyride.R
import inc.`fun`.joyride.ServerSettings

/**
 * [art] is a still picture for lists and messages. [x] and [y] are the point that taps, inside a 44 dp box.
 * [half] is the size [Grains] draws at, and loose grains start [spread] from that point, all in dp.
 */
internal enum class Pointer(val art: Int, val x: Float, val y: Float, val half: Float, val spread: Float) {
    HALO(R.drawable.pointer_halo, 22f, 22f, 41f, 27f),
    ARROW(R.drawable.pointer_arrow, 4.3f, 3f, 34f, 5f),
    COMET(R.drawable.pointer_comet, 6.2f, 6.2f, 36f, 8f),
}

internal enum class Glow(val strength: Float) { CALM(.6f), NORMAL(1f), VIVID(1.5f) }

internal enum class Speed(val rate: Float) { SLOW(.8f), NORMAL(1f), FAST(1.3f) }

/** A small × at the screen edge that ends the session. It is off by default where Android shows Halo's chip in the status bar. */
internal enum class CloseButton { ON, OFF }

/** What reads English aloud. Every other language uses the phone. */
internal enum class EnglishVoice(val title: String) { PHONE("Phone"), SERVER("My voice server") }

/** What answers the user. A change counts from the next session. */
internal enum class Source(val title: String) { OPENAI("OpenAI voice"), SERVER("My server"), LIVE("GPT-Live") }

internal val Enum<*>.label get() = (this as? Source)?.title ?: (this as? EnglishVoice)?.title ?: name.lowercase().replaceFirstChar(Char::uppercase)

/** How Halo looks and sounds. Every change applies at once, also during a session, except [source]. */
internal class Look(private val context: Context) {
    private val store = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    private val server = ServerSettings(context)
    private val speech = ServerSettings(context, ServerSettings.SPEECH)

    var pointer: Pointer
        get() = pick<Pointer>(store.getString("pointer", null)) ?: Pointer.HALO
        set(value) = store.edit().putString("pointer", value.name).apply()
    var glow: Glow
        get() = pick<Glow>(store.getString("glow", null)) ?: Glow.NORMAL
        set(value) = store.edit().putString("glow", value.name).apply()
    var speed: Speed
        get() = pick<Speed>(store.getString("speed", null)) ?: Speed.NORMAL
        set(value) = store.edit().putString("speed", value.name).apply()

    /** Whether Android shows a running session as a chip in the status bar. */
    private val chip get() = Build.VERSION.SDK_INT >= 36 && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1 &&
        context.getSystemService(NotificationManager::class.java)!!.run { areNotificationsEnabled() && canPostPromotedNotifications() }

    var closeButton: CloseButton
        get() = pick<CloseButton>(store.getString("close_button", null)) ?: if (chip) CloseButton.OFF else CloseButton.ON
        set(value) = store.edit().putString("close_button", value.name).apply()

    /** Stays on the phone until the voice server has an address, a model and a voice. */
    var englishVoice: EnglishVoice
        get() = if (speech.enabled) EnglishVoice.SERVER else EnglishVoice.PHONE
        set(value) { speech.enabled = value == EnglishVoice.SERVER }

    /** Stays on OpenAI until the server has an address and a model. GPT-Live only talks, so it needs the server for the screen. */
    var source: Source
        get() = if (!server.enabled) Source.OPENAI else if (store.getBoolean("live", false)) Source.LIVE else Source.SERVER
        set(value) {
            store.edit().putBoolean("live", value == Source.LIVE).apply()
            server.enabled = value != Source.OPENAI
        }

    /** Relative to the speech rate chosen in Android's own settings. */
    val rate get() = speed.rate * Settings.Secure.getInt(context.contentResolver, Settings.Secure.TTS_DEFAULT_RATE, 100) / 100f

    /** Carries out a spoken change and returns what to say. [panel] shows or hides the settings panel. */
    fun change(setting: String, value: String, panel: (Boolean) -> Unit): Line {
        val now = when (setting) {
            "panel" -> return when (value.lowercase()) {
                "open" -> Phrases.settingsOpen.also { panel(true) }
                "close" -> Phrases.settingsClosed.also { panel(false) }
                else -> Phrases.noSetting
            }
            "pointer" -> pick<Pointer>(value)?.also { pointer = it }
            "glow" -> pick<Glow>(value)?.also { glow = it }
            "speed" -> pick<Speed>(value)?.also { speed = it }
            "close button" -> pick<CloseButton>(value)?.also { closeButton = it }
            "english voice" -> return pick<EnglishVoice>(value)?.let {
                englishVoice = it
                if (englishVoice == it) Phrases.voiceChanged(it) else Phrases.noVoiceServer
            } ?: Phrases.noSetting
            "model" -> return pick<Source>(value)?.let {
                source = it
                if (source == it) Phrases.modelChanged(it.title) else Phrases.noServer
            } ?: Phrases.noSetting
            else -> null
        }
        return if (now == null) Phrases.noSetting else Phrases.changed(setting, now.label)
    }

    /** Runs [changed] when [view] appears and after each change while it is on screen. */
    fun watch(view: View, changed: () -> Unit) {
        val stores = listOf(store, server.store, speech.store)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changed() }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                stores.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
                changed()
            }
            override fun onViewDetachedFromWindow(view: View) =
                stores.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
        })
    }

    companion object {
        inline fun <reified E : Enum<E>> pick(value: String?): E? =
            enumValues<E>().firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}
