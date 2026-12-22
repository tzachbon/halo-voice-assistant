package inc.`fun`.joyride.skydive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import java.util.Locale
import java.util.concurrent.Executors

/** Skydive answers in text, so read it aloud. All calls run on the main thread. */
internal class LabelSpeech(
    private val speaker: Speaker,
    private val later: (Long, () -> Unit) -> Unit,
    private val microphone: Microphone,
    private var language: String,
    private val changed: (String) -> Unit
) {
    interface Speaker {
        /** Guesses the language of [text]. It may answer late or never. */
        fun detect(text: String, done: (Guess?) -> Unit)
        /** [online] allows a voice that needs the network. */
        fun speak(words: Words, id: String, online: Boolean): Boolean
        fun stop()
        fun shutdown()
    }

    interface Microphone {
        /** Runs [ready] once recording has stopped. */
        fun hold(ready: () -> Unit)
        fun release()
    }

    private companion object {
        const val DETECT_MS = 1_000L
        const val START_MS = 4_000L
    }

    private var serial = 0
    private var current: String? = null
    private var words: Words? = null
    private var online = true
    private var started = false
    private var replying = false
    private var closed = false

    val speaking get() = current != null

    fun reply(text: String) = detected(text, isReply = true)

    /** Progress is optional. It must never cut off an answer. */
    fun status(text: String) { if (!replying) detected(text, isReply = false) }

    /** One of Halo's own lines, in the language of the conversation. */
    fun say(line: Line) {
        if (closed) return
        val known = line.words(language)
        val id = begin(maxOf(known.text.length, known.english?.length ?: 0))
        replying = true
        microphone.hold { speak(id, known) }
    }

    private fun detected(raw: String, isReply: Boolean) {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (closed || text.isEmpty()) return
        val id = begin(text.length)
        replying = isReply
        var quiet = false
        var known: Words? = null
        fun proceed() { known?.let { if (quiet) speak(id, it) } }
        fun decide(guess: Guess?) {
            // A late answer says nothing about a newer reply.
            if (known != null || current != id || closed) return
            val next = Voices.next(language, text, guess)
            // Skydive's progress notes may not be in the language of the conversation.
            if (isReply && next != language) {
                language = next
                changed(next)
            }
            known = Words(text, next)
            proceed()
        }
        microphone.hold {
            quiet = true
            proceed()
        }
        speaker.detect(text, ::decide)
        if (known == null) later(DETECT_MS) { decide(null) }
    }

    private fun begin(length: Int): String {
        val id = "joyride-${++serial}"
        current = id
        started = false
        // A missing engine callback must not keep the microphone paused.
        later(5_000L + length * 150L) { giveUp(id) }
        return id
    }

    private fun speak(id: String, words: Words, online: Boolean = true) {
        if (current != id || closed) return
        this.words = words
        this.online = online
        if (!speaker.speak(words, id, online)) return failed(id)
        // A voice that needs the network can hang without reporting an error.
        if (online) later(START_MS) { if (current == id && !started) failed(id) }
    }

    fun started(id: String) { if (current == id) started = true }

    /** Try once more with a voice on the phone, so an answer is never lost. */
    fun failed(id: String) {
        if (current != id || closed) return
        val words = words
        if (!online || words == null) return giveUp(id)
        speak(begin(words.text.length), words, online = false)
    }

    // Let the last word leave the room before the microphone reopens.
    fun finished(id: String) { if (current == id) later(250L) { release(id) } }

    private fun giveUp(id: String) {
        if (closed || current != id) return
        // The engine may still be reading the previous reply.
        speaker.stop()
        release(id)
    }

    private fun release(id: String) {
        if (closed || current != id) return
        current = null
        words = null
        replying = false
        microphone.release()
    }

    fun shutdown() {
        if (closed) return
        closed = true
        speaker.shutdown()
    }
}

internal fun labelSpeech(context: Context, main: Handler, microphone: SessionMicrophone, settings: VoiceSettings): LabelSpeech {
    lateinit var speech: LabelSpeech
    val voice = SystemVoice(context.applicationContext, main, settings,
        { speech.started(it) }, { speech.finished(it) }, { speech.failed(it) })
    speech = LabelSpeech(voice, { ms, run -> main.postDelayed(run, ms) }, object : LabelSpeech.Microphone {
        override fun hold(ready: () -> Unit) {
            voice.focus(true)
            microphone.hold(ready)
        }
        override fun release() {
            voice.focus(false)
            microphone.release()
        }
    }, settings.language) { settings.language = it }
    return speech
}

private class SystemVoice(private val context: Context, private val main: Handler, private val settings: VoiceSettings,
    onStarted: (String) -> Unit, done: (String) -> Unit, private val failed: (String) -> Unit) : LabelSpeech.Speaker {
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()
    private val worker = Executors.newSingleThreadExecutor()
    private var ready: Boolean? = null
    private var waiting: Triple<Words, String, Boolean>? = null
    private var voices = emptyMap<VoiceOption, Voice>()
    private val engine: TextToSpeech = TextToSpeech(context) { status ->
        main.post { started(status == TextToSpeech.SUCCESS) }
    }

    init {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { main.post { onStarted(id) } }
            override fun onDone(id: String) { main.post { done(id) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { main.post { failed(id) } }
            override fun onStop(id: String, interrupted: Boolean) = onDone(id)
        })
    }

    private fun started(ok: Boolean) {
        ready = ok
        if (ok) engine.setAudioAttributes(attributes) else Log.w("Joyride", "Text to speech is unavailable")
        val next = waiting ?: return
        waiting = null
        val (words, id, online) = next
        if (!speak(words, id, online)) failed(id)
    }

    fun focus(wanted: Boolean) {
        if (wanted) audio?.requestAudioFocus(request) else audio?.abandonAudioFocusRequest(request)
    }

    override fun detect(text: String, done: (Guess?) -> Unit) = worker.execute {
        val guess = try {
            context.getSystemService(TextClassificationManager::class.java)?.textClassifier
                ?.detectLanguage(TextLanguage.Request.Builder(text).build())
                ?.takeIf { it.localeHypothesisCount > 0 }
                ?.let { found -> found.getLocale(0).let { Guess(Voices.language(it.language), found.getConfidenceScore(it)) } }
        } catch (e: RuntimeException) {
            Log.w("Joyride", "Could not detect a language: " + e.javaClass.simpleName)
            null
        }
        main.post { done(guess) }
    }

    override fun speak(words: Words, id: String, online: Boolean) = when (ready) {
        null -> { waiting = Triple(words, id, online); true }
        // The engine rejects longer text. Skydive is asked for one short sentence.
        true -> engine.speak(prepare(words, online && connected()).take(TextToSpeech.getMaxSpeechInputLength()),
            TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
        false -> false
    }

    private fun connected(): Boolean {
        val networks = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return networks.getNetworkCapabilities(networks.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun use(language: String, online: Boolean): Boolean {
        val best = Voices.best(voices.keys, language, settings.regions(language), settings.voice(language), online)
        return best != null && engine.setVoice(voices.getValue(best)) == TextToSpeech.SUCCESS
    }

    private fun useAny(language: String) =
        engine.setLanguage(Locale.forLanguageTag(language)) >= TextToSpeech.LANG_AVAILABLE

    /** Sets the voice and returns the text it can read. */
    private fun prepare(words: Words, online: Boolean): String {
        if (voices.isEmpty()) voices = Voices.of(engine)
        val listed = voices.keys.any { it.language == words.language }
        if (use(words.language, online)) return words.text
        // Not every engine lists its voices.
        if ((words.english == null || !listed) && useAny(words.language)) return words.text
        if (words.english != null && (use("en", online) || useAny("en"))) return words.english
        engine.defaultVoice?.let(engine::setVoice)
        return words.english ?: words.text
    }

    override fun stop() {
        waiting = null
        engine.stop()
    }

    override fun shutdown() {
        waiting = null
        worker.shutdown()
        focus(false)
        engine.shutdown()
    }
}
