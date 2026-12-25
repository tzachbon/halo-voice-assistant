package inc.`fun`.joyride.skydive

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Turns the user's speech into text with the phone's own recognizer. Main thread only. */
internal class Listener(private val context: Context, private val events: Events) : Ears {
    interface Events {
        /** From 0 to 1. */
        fun loud(level: Float)
        /** What is true now, for a sentence that begins now. */
        fun stamp(id: String): Turn
        /** The user begins to talk. */
        fun began()
        /** They are done, and what they said was dealt with. Not needed after [heard] or [nothing]. */
        fun rested() {}
        fun ended()
        /** The user finished a sentence, and it is their own words. */
        fun heard(request: Request)
        /** Only from a voice of its own: a finished sentence that is no answer, no stop and no goodbye. */
        fun finished(request: Request) {}
        /** The voice model waits for something for the sentence with this ID. */
        fun handed(id: String) {}
        /** Whether nothing will come from Halo for that sentence any more. */
        fun silent(id: String) = false
        /** Something was said, by the user or by Halo. */
        fun line(text: String) {}
        /** Nothing was said, or it could not be understood. */
        fun nothing()
        fun failed(code: Int)
    }

    companion object {
        /** Halo is the assistant, so Android's default can be Halo itself, which recognizes nothing. */
        fun services(context: Context): List<ComponentName> = context.packageManager
            .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), PackageManager.ResolveInfoFlags.of(0))
            // What it hears becomes a request, so only an app that came with the phone may do this.
            .filter { it.serviceInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .filter { it.packageName != context.packageName }
            .sortedBy {
                // The app that Android itself uses for speech on most phones comes first.
                if (it.packageName == "com.google.android.tts") 0 else if (it.packageName.startsWith("com.google.")) 1 else 2
            }

        private const val START_MS = 5_000L

        fun intent(language: String, switch: Boolean = true): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == "he") "he-IL" else if (language == "en") "en-US" else language)
            .apply {
                // One recognizer listens for one language, so let it change between the two Halo speaks itself.
                if (switch && Build.VERSION.SDK_INT >= 34) putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    .putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, arrayListOf("en-US", "he-IL"))
            }

        fun create(context: Context): SpeechRecognizer? {
            services(context).firstOrNull()?.let { return SpeechRecognizer.createSpeechRecognizer(context, it) }
            return if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null
        }
    }

    private var engine: SpeechRecognizer? = null
    private var busy = false
    // Results of a cancelled turn can still arrive.
    private var turn = 0

    private val main = Handler(Looper.getMainLooper())

    /** [switch] lets Android 14 and later move between English and Hebrew. It fails when one of them is not installed. */
    override fun listen(language: String, switch: Boolean) {
        cancel()
        val engine = engine ?: create(context)?.also { engine = it } ?: return events.failed(SpeechRecognizer.ERROR_CLIENT)
        val mine = ++turn
        // Not every speech app says when the user begins.
        var began = events.stamp("$mine")
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onRmsChanged(db: Float) { if (mine == turn) events.loud(((db + 2) / 12).coerceIn(0f, 1f)) }
            override fun onEndOfSpeech() { if (mine == turn) events.ended() }
            override fun onResults(results: Bundle) {
                if (mine != turn) return
                turn++
                busy = false
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (text.isEmpty()) events.nothing() else events.heard(Request(began, Lane.PHONE, text))
            }
            override fun onError(code: Int) {
                if (mine != turn) return
                turn++
                main.removeCallbacksAndMessages(null)
                busy = false
                if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) events.nothing()
                else events.failed(code)
            }
            override fun onReadyForSpeech(params: Bundle?) { if (mine == turn) main.removeCallbacksAndMessages(null) }
            override fun onBeginningOfSpeech() {
                if (mine != turn) return
                began = events.stamp("$mine")
                events.began()
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onPartialResults(results: Bundle?) {}
            override fun onEvent(type: Int, params: Bundle?) {}
        })
        busy = true
        engine.startListening(intent(language, switch))
        // Android 13 and 14 say nothing when the speech app cannot be reached.
        main.postDelayed({
            if (mine == turn) {
                close()
                events.failed(SpeechRecognizer.ERROR_CLIENT)
            }
        }, START_MS)
    }

    /** Android 13 can hand a cancelled result to the next listener, so an unfinished turn takes its engine along. */
    override fun cancel() {
        turn++
        if (busy) close()
    }

    override fun close() {
        turn++
        main.removeCallbacksAndMessages(null)
        busy = false
        engine?.destroy()
        engine = null
    }
}
