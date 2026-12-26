package inc.`fun`.joyride.skydive

import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.view.View
import inc.`fun`.joyride.Choice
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

/** Who sees the screen and does the work, who listens and talks, and who answers questions. [PHONE] can only do the second. */
internal enum class Provider(val title: String) { CHATGPT("ChatGPT"), SELF("Self-hosted"), PHONE("On this phone") }

internal val Enum<*>.label get() = (this as? Provider)?.title ?: name.lowercase().replaceFirstChar(Char::uppercase)

/** How Halo looks and sounds. Every change applies at once, also during a session, except [brain], [voice] and [talk]. */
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

    /** The apps where Halo may press Send after a yes. In any other, such as one that sends money, that tap is the user's. */
    var sendApps: Set<String>
        get() = store.getStringSet("send_apps", null)?.toSet() ?: MESSENGERS
        set(value) = store.edit().putStringSet("send_apps", value).apply()

    /** Whether Halo may do that in [app]. One without an icon on the home screen is not in the list, so the user could not turn it off. */
    fun sends(app: String?) = app != null && app in sendApps &&
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app), PackageManager.ResolveInfoFlags.of(0)).isNotEmpty()

    /** Stays on ChatGPT until the user's server has an address and a model. */
    var brain: Provider
        get() = if (server.enabled) Provider.SELF else Provider.CHATGPT
        set(value) {
            // The voice was once chosen together with this, so keep what it is now.
            voice = voice
            server.enabled = value == Provider.SELF
        }

    /** ChatGPT is GPT-Live. With SELF the phone's speech app listens, and the user's voice server or the phone reads. With PHONE nothing leaves the phone. */
    var voice: Provider
        get() = pick<Provider>(store.getString("voice", null)) ?:
            // Chosen before there were two settings. OpenAI voice did both jobs.
            if (server.enabled && !store.getBoolean("live", false)) Provider.SELF else Provider.CHATGPT
        set(value) = store.edit().putString("voice", value.name).apply()

    /** Who answers questions, or null when nothing was stored yet. */
    val picked: Provider? get() = pick<Provider>(store.getString("talk", null))
    /** Who answers questions. [Choice] says who that is until it is stored. */
    var talk: Provider
        get() = choice.talk
        set(value) = store.edit().putString("talk", value.name).apply()

    private val choice get() = Choice(brain, voice, picked)
    /** Whether anything needs the ChatGPT sign-in. */
    val chatGpt get() = choice.chatGpt

    /** Whether talks are kept on the phone. Turning it off leaves the old ones. */
    var keepTalks: Boolean
        get() = store.getBoolean("keep_talks", true)
        set(value) = store.edit().putBoolean("keep_talks", value).apply()

    /** Whether a talk with ChatGPT's voice goes on when the screen locks. */
    var talkLocked: Boolean
        get() = store.getBoolean("talk_locked", true)
        set(value) = store.edit().putBoolean("talk_locked", value).apply()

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
            // Only the phone and a voice server can change how fast they read.
            "speed" -> if (voice == Provider.CHATGPT) return Phrases.noSpeed else pick<Speed>(value)?.also { speed = it }
            "close button" -> pick<CloseButton>(value)?.also { closeButton = it }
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
        // Messengers and assistants. No browsers, because any page can call a button Send, and no mail, because Halo may not see who gets it.
        val MESSENGERS = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
            "org.thoughtcrime.securesms", "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.google.android.apps.dynamite", "com.facebook.orca",
            "com.instagram.android", "com.discord", "com.Slack", "com.microsoft.teams", "com.viber.voip", "jp.naver.line.android",
            "com.openai.chatgpt", "com.anthropic.claude", "com.google.android.apps.bard")

        inline fun <reified E : Enum<E>> pick(value: String?): E? =
            enumValues<E>().firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}
