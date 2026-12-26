package inc.`fun`.joyride.skydive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import inc.`fun`.joyride.ServerSettings
import java.util.Locale
import java.util.concurrent.Executors

/** The model answers in text, so read it aloud. All calls run on the main thread. */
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
        /** What was read of the text with this [id] so far. Empty when nobody can tell. */
        fun read(id: String) = ""
        /** Asks other apps to be quiet. */
        fun focus(wanted: Boolean) {}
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
        // Android reads at most 4,000 characters at once.
        const val LONGEST = 4_000
    }

    /** Runs whenever the speaker falls silent. */
    var idle: () -> Unit = {}

    private var serial = 0
    private var current: String? = null
    private var words: Words? = null
    private var told: ((Boolean) -> Unit)? = null
    private var ended: ((String?) -> Unit)? = null
    private var online = true
    private var started = false
    private var done = false
    private var closed = false

    val speaking get() = current != null

    /** [ended] learns what was read of [text] once it is over, or null for all of it. */
    fun reply(text: String, ended: ((String?) -> Unit)? = null) = detected(text, ended)

    /** The user switched language in a request that has no spoken reply. */
    fun follow(code: String) {
        val next = Voices.known(code) ?: return
        if (closed || next == language) return
        language = next
        changed(next)
    }

    /** One of Halo's own lines, in the language of the conversation. [told] learns whether all of it was read, and [ended] how much. */
    fun say(line: Line, ended: ((String?) -> Unit)? = null, told: ((Boolean) -> Unit)? = null) {
        if (closed) return
        fun refuse(told: (Boolean) -> Unit) { ended?.invoke(""); told(false) }
        val known = if (told == null) line.words(language) else line.announcement(language) ?: return refuse(told)
        val length = maxOf(known.text.length, known.english?.length ?: 0)
        // The end would be cut off, so all of it cannot be read.
        if (told != null && length > LONGEST) return refuse(told)
        val id = replace(length, ended, told)
        microphone.hold { speak(id, known) }
    }

    private fun detected(raw: String, ended: ((String?) -> Unit)?) {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (closed || text.isEmpty()) return
        val id = replace(text.length, ended)
        var quiet = false
        var known: Words? = null
        fun proceed() { known?.let { if (quiet) speak(id, it) } }
        fun decide(guess: Guess?) {
            // A late answer says nothing about a newer reply.
            if (known != null || current != id || closed) return
            val next = Voices.next(language, text, guess)
            if (next != language) {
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

    /** The text that is current now is over. */
    private fun over(all: Boolean = false) { ended.also { ended = null }?.invoke(if (all) null else current?.let(speaker::read).orEmpty()) }

    private fun replace(length: Int, ended: ((String?) -> Unit)?, told: ((Boolean) -> Unit)? = null): String {
        over()
        this.ended = ended
        // The engine may still be reading the last text, or waiting to.
        if (current != null) speaker.stop()
        words = null
        val before = this.told
        this.told = told
        return begin(length).also { before?.invoke(false) }
    }

    private fun begin(length: Int): String {
        val id = "joyride-${++serial}"
        current = id
        started = false
        done = false
        // A missing engine callback must not keep the microphone paused.
        later(5_000L + length * 150L) { failed(id) }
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
        if (current != id || closed || done) return
        val words = words
        if (!online || words == null) return giveUp(id)
        speak(begin(words.text.length), words, online = false)
    }

    // Let the last word leave the room before the microphone reopens.
    fun finished(id: String) {
        if (current != id || closed || done) return
        done = true
        over(all = true)
        later(250L) { release(id) }
        told.also { told = null }?.invoke(true)
    }

    private fun giveUp(id: String) {
        if (closed || current != id) return
        over()
        // The engine may still be reading the previous reply.
        speaker.stop()
        release(id)
    }

    private fun release(id: String) {
        if (closed || current != id) return
        current = null
        words = null
        microphone.release()
        told.also { told = null }?.invoke(false)
        idle()
    }

    /** Stops reading, such as when the user already answered by touch. */
    fun hush() { current?.let(::giveUp) }

    fun shutdown() {
        if (closed) return
        over()
        closed = true
        speaker.shutdown()
    }
}

internal fun labelSpeech(context: Context, main: Handler, microphone: SessionMicrophone, settings: VoiceSettings, refused: () -> Unit): LabelSpeech {
    lateinit var speech: LabelSpeech
    val voice = Outside.now.voice(context.applicationContext, main, settings,
        { speech.started(it) }, { speech.finished(it) }, { speech.failed(it) }, refused)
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

internal class SystemVoice(private val context: Context, private val main: Handler, private val settings: VoiceSettings,
    private val onStarted: (String) -> Unit, private val done: (String) -> Unit, private val failed: (String) -> Unit,
    /** The voice server will not work as it is set up. Runs once. */
    private val refused: () -> Unit) : LabelSpeech.Speaker {
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()
    private val worker = Executors.newSingleThreadExecutor()
    private val server = ServerSettings(context, ServerSettings.SPEECH)
    private val cloud = ServerVoice(server, attributes)
    private var useless = false
    // The user chose a voice that keeps everything on the phone, so no server and no online voice may read.
    private val offline = Look(context).voice == Provider.PHONE
    private var ready: Boolean? = null
    private var waiting: Triple<Words, String, Boolean>? = null
    private var voices = emptyMap<VoiceOption, Voice>()
    // What the phone reads now, and where it is. A voice server doesn't say that.
    private class Place(val id: String, val text: String) { @Volatile var at = 0 }
    @Volatile private var place: Place? = null
    override fun read(id: String) = place?.takeIf { it.id == id }?.let { it.text.take(it.at) }.orEmpty()
    private val engine: TextToSpeech = TextToSpeech(context) { status ->
        main.post { started(status == TextToSpeech.SUCCESS) }
    }

    init {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                // Times only, never words. Used to measure how fast Halo answers.
                Diary.note("speaking")
                main.post { onStarted(id) }
            }
            // From here on, the word at [start] is read.
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { place?.takeIf { it.id == id }?.at = start }
            override fun onDone(id: String) { Diary.note("spoken"); main.post { done(id) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { Diary.note("speech stopped"); main.post { failed(id) } }
            override fun onError(id: String, code: Int) { Diary.note("speech error $code"); main.post { failed(id) } }
            override fun onStop(id: String, interrupted: Boolean) = onError(id)
        })
    }

    private fun started(ok: Boolean) {
        ready = ok
        if (ok) engine.setAudioAttributes(attributes) else Diary.note("text to speech is unavailable")
        val next = waiting ?: return
        waiting = null
        val (words, id, online) = next
        if (!phone(words, id, online)) failed(id)
    }

    override fun focus(wanted: Boolean) {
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

    override fun speak(words: Words, id: String, online: Boolean): Boolean {
        cloud.stop()
        if (offline || !online || useless || words.language != "en" || !server.enabled || !context.online()) return phone(words, id, online)
        // The phone could still be reading the text before this one.
        engine.stop()
        waiting = null
        Diary.note("say with the user's server")
        cloud.speak(words.text, Look(context).rate, { Diary.note("speaking"); main.post { onStarted(id) } },
            { Diary.note("spoken"); main.post { done(id) } },
            // LabelSpeech then tries again with the phone.
            { why ->
                val status = (why as? ServerVoice.Refused)?.status
                Diary.note("voice server failed: ${why.javaClass.simpleName}" + (status?.let { " $it" } ?: ""))
                main.post {
                    if (status != null && !useless) {
                        useless = true
                        refused()
                    }
                    failed(id)
                }
            })
        return true
    }

    private fun phone(words: Words, id: String, online: Boolean) = when (ready) {
        null -> { waiting = Triple(words, id, online); true }
        // The engine rejects longer text. The model is asked for one short sentence.
        true -> prepare(words, online && context.online())?.let {
            Diary.note("say with ${if (engine.voice?.isNetworkConnectionRequired == true) "an online" else "a local"} voice")
            engine.setSpeechRate(Look(context).rate)
            place = Place(id, it)
            engine.speak(it.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
        } ?: false
        false -> false
    }

    private fun use(option: VoiceOption) = engine.setVoice(voices.getValue(option)) == TextToSpeech.SUCCESS

    private fun use(language: String, online: Boolean) =
        Voices.usable(voices.keys, language, settings.regions(language), settings.voice(language), online).any(::use)

    private fun useAny(language: String) =
        engine.setLanguage(Locale.forLanguageTag(language)) >= TextToSpeech.LANG_AVAILABLE

    /** Sets the voice and returns the text it can read, or null when no voice can speak now. */
    private fun prepare(words: Words, allowed: Boolean): String? {
        if (voices.isEmpty()) voices = Voices.of(engine)
        // Someone who chose a voice on the phone gets no online one instead, in any language.
        fun localOnly(language: String) = offline || Voices.localOnly(voices.keys, settings.voice(language))
        val online = allowed && !localOnly(words.language)
        if (voices.isEmpty()) {
            // Not every engine lists its voices, so let it choose.
            fun mayUse(voice: Voice?, language: String) = when {
                localOnly(words.language) || localOnly(language) -> voice?.isNetworkConnectionRequired == false
                else -> allowed || voice?.isNetworkConnectionRequired != true
            }
            if (useAny(words.language) && mayUse(engine.voice, words.language)) return words.text
            if (words.english != null && useAny("en") && mayUse(engine.voice, "en")) return words.english
            val other = engine.defaultVoice
            if (words.exact || !mayUse(other, Voices.language(other?.locale?.language.orEmpty()))) return null
            other?.let(engine::setVoice)
            return words.english ?: words.text
        }
        if (use(words.language, online)) return words.text
        // The engine's own choice could need the network, so take only a voice that can speak now.
        val found = use("en", online) && (words.english != null || !words.exact) ||
            !words.exact && voices.keys.filter { it.installed && (!it.online || online && !localOnly(it.language)) }.any(::use)
        return if (found) words.english ?: words.text else null
    }

    override fun stop() {
        cloud.stop()
        waiting = null
        engine.stop()
    }

    override fun shutdown() {
        cloud.stop()
        waiting = null
        worker.shutdown()
        focus(false)
        engine.shutdown()
    }
}
