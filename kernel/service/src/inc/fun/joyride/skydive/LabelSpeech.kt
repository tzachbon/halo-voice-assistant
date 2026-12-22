package inc.`fun`.joyride.skydive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log

/** Skydive answers in text, so read it aloud. All calls run on the main thread. */
internal class LabelSpeech(
    private val speaker: Speaker,
    private val later: (Long, () -> Unit) -> Unit,
    private val microphone: Microphone
) {
    interface Speaker {
        fun speak(text: String, id: String): Boolean
        fun stop()
        fun shutdown()
    }

    interface Microphone {
        /** Runs [ready] once recording has stopped. */
        fun hold(ready: () -> Unit)
        fun release()
    }

    private var serial = 0
    private var current: String? = null
    private var replying = false
    private var closed = false

    fun reply(text: String) = say(text, isReply = true)

    /** Progress is optional. It must never cut off an answer. */
    fun status(text: String) { if (!replying) say(text, isReply = false) }

    private fun say(raw: String, isReply: Boolean) {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (closed || text.isEmpty()) return
        val id = "joyride-${++serial}"
        current = id
        replying = isReply
        microphone.hold {
            if (current == id && !closed && !speaker.speak(text, id)) {
                // The engine may still be reading the previous reply.
                speaker.stop()
                release(id)
            }
        }
        if (current != id) return
        // A missing engine callback must not keep the microphone paused.
        later(5_000L + text.length * 150L) {
            if (current == id) {
                speaker.stop()
                release(id)
            }
        }
    }

    // Let the last word leave the room before the microphone reopens.
    fun finished(id: String) { if (current == id) later(250L) { release(id) } }

    private fun release(id: String) {
        if (closed || current != id) return
        current = null
        replying = false
        microphone.release()
    }

    fun shutdown() {
        if (closed) return
        closed = true
        speaker.shutdown()
    }

    companion object {
        fun create(context: Context, main: Handler, microphone: SessionMicrophone): LabelSpeech {
            lateinit var speech: LabelSpeech
            val voice = SystemVoice(context.applicationContext, main) { speech.finished(it) }
            speech = LabelSpeech(voice, { ms, run -> main.postDelayed(run, ms) }, object : Microphone {
                override fun hold(ready: () -> Unit) {
                    voice.focus(true)
                    microphone.hold(ready)
                }
                override fun release() {
                    voice.focus(false)
                    microphone.release()
                }
            })
            return speech
        }
    }
}

private class SystemVoice(context: Context, main: Handler, done: (String) -> Unit) : LabelSpeech.Speaker {
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()
    private var ready: Boolean? = null
    private var waiting: Pair<String, String>? = null
    private val engine: TextToSpeech = TextToSpeech(context) { status ->
        main.post { started(status == TextToSpeech.SUCCESS) }
    }

    init {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { main.post { done(id) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) = onDone(id)
            override fun onStop(id: String, interrupted: Boolean) = onDone(id)
        })
    }

    private fun started(ok: Boolean) {
        ready = ok
        if (ok) engine.setAudioAttributes(attributes) else Log.w("Joyride", "Text to speech is unavailable")
        // If this fails, the caller's timeout reopens the microphone.
        waiting?.let { (text, id) -> speak(text, id) }
        waiting = null
    }

    fun focus(wanted: Boolean) {
        if (wanted) audio?.requestAudioFocus(request) else audio?.abandonAudioFocusRequest(request)
    }

    override fun speak(text: String, id: String) = when (ready) {
        null -> { waiting = text to id; true }
        // The engine rejects longer text. Skydive is asked for one short sentence.
        true -> engine.speak(text.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
        false -> false
    }

    override fun stop() {
        waiting = null
        engine.stop()
    }

    override fun shutdown() {
        waiting = null
        focus(false)
        engine.shutdown()
    }
}
