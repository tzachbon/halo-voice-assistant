package inc.`fun`.joyride.skydive

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import com.k2fsa.sherpa.onnx.*
import inc.`fun`.joyride.PhoneVoice
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.math.log10
import kotlin.math.sqrt

/** Turns speech into text with models inside Halo, so the sound never leaves the phone. It never falls back to the phone's own recognizer. Main thread only. */
internal class PhoneEars(private val context: Context, private val events: Listener.Events) : Ears {
    /** Too little free memory. Starting anyway could make Android close Halo. */
    class NoRoom : Exception()

    private companion object {
        // The models are loaded, used and released only here, one thing after the other. All sessions share it, so a new one
        // measures the free memory only after the last one has given its own back.
        val worker = Executors.newSingleThreadExecutor { Thread(it, "Halo-ears").apply { isDaemon = true } }
    }

    private val main = Handler(Looper.getMainLooper())
    private var engine: PhoneEngine? = null
    private var microphone: AudioRecord? = null
    @Volatile private var turn = 0
    private val hebrew = context.resources.configuration.locales.let { all -> (0 until all.size()).any { Voices.language(all[it].language) == "he" } }

    override suspend fun open(before: List<Said.Line>) = withContext(worker.asCoroutineDispatcher()) {
        val files = PhoneVoice(context)
        check(files.ready)
        if (!PhoneVoice.room(context)) throw NoRoom()
        engine = PhoneEngine(files::path)
    }

    @SuppressLint("MissingPermission") // A session starts only with it, and losing it is caught below.
    override fun listen(language: String, switch: Boolean) {
        cancel()
        val mine = turn
        val record = try {
            // Two seconds, because the last sentence can still be on its way when the next one begins.
            AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(PhoneEngine.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(PhoneEngine.RATE * 4).build()
        } catch (_: RuntimeException) { null }
        // When this fails, it is not recording, and is released below.
        runCatching { record?.startRecording() }
        if (record?.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record?.release()
            return events.failed(SpeechRecognizer.ERROR_AUDIO)
        }
        microphone = record
        // What was true when the user began to talk.
        var stamp = events.stamp("$mine")
        worker.execute {
            fun tell(what: () -> Unit) = main.post { if (mine == turn) what() }
            try {
                val engine = checkNotNull(engine)
                val sound = engine.sentence({ part ->
                    var size = 0
                    while (size < part.size) {
                        val read = record.read(part, size, part.size - size)
                        if (read <= 0) break
                        size += read
                    }
                    size == part.size
                }, { mine == turn }, { tell { stamp = events.stamp("$mine"); events.began() } }) { tell { events.loud(it) } }
                record.stop()
                if (mine != turn) return@execute
                if (sound == null) { tell(events::nothing); return@execute }
                tell(events::ended)
                val text = engine.write(sound, Voices.heard(engine.language(sound), language, hebrew))
                tell { if (text.none(Char::isLetterOrDigit)) events.nothing() else events.heard(Request(stamp, Lane.PHONE, text)) }
            } catch (_: java.io.IOException) {
                tell { events.failed(SpeechRecognizer.ERROR_AUDIO) }
            } catch (_: RuntimeException) {
                tell { events.failed(SpeechRecognizer.ERROR_CLIENT) }
            } finally { record.release() }
        }
    }

    override fun cancel() {
        turn++
        // The worker releases it. It can have done so already.
        microphone?.let { runCatching { it.stop() } }
        microphone = null
    }

    override fun close() {
        cancel()
        worker.execute {
            engine?.close()
            engine = null
        }
    }
}

/** The models: one that notices speech, one that tells the language, and one that writes down each of Halo's two languages. One thread only. */
internal class PhoneEngine(path: (String) -> String) : AutoCloseable {
    companion object {
        const val RATE = 16_000
        private const val PART = 512
        // Nobody says anything. Halo then listens again, like with the phone's recognizer.
        private const val SILENCE = 8 * RATE
        private const val LONGEST = 40 * RATE
        // The detector notices a word a moment after it began, and a lost "no" or "don't" could turn an answer around.
        private const val BEFORE = 3 * RATE / 10
        // The Hebrew model writes the end of a sentence only after some silence.
        private val AFTER = FloatArray(3 * RATE / 2)
    }

    private val closing = mutableListOf<() -> Unit>()
    private fun <T> T.closes(how: (T) -> Unit) = also { closing.add { how(it) } }
    private val speech: Vad
    private val languages: SpokenLanguageIdentification
    private val english: OfflineRecognizer
    private val hebrew: OnlineRecognizer

    init {
        try {
            speech = Vad(config = VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = path("speech.onnx"), threshold = .5f,
                minSilenceDuration = .8f, minSpeechDuration = .1f, windowSize = PART, maxSpeechDuration = 30f), sampleRate = RATE, numThreads = 1)).closes(Vad::release)
            languages = SpokenLanguageIdentification(config = SpokenLanguageIdentificationConfig(whisper = SpokenLanguageIdentificationWhisperConfig(
                encoder = path("language-encoder.onnx"), decoder = path("language-decoder.onnx")), numThreads = 4)).closes(SpokenLanguageIdentification::release)
            english = OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(transducer = OfflineTransducerModelConfig(
                encoder = path("en-encoder.onnx"), decoder = path("en-decoder.onnx"), joiner = path("en-joiner.onnx")),
                tokens = path("en-tokens.txt"), modelType = "nemo_transducer", numThreads = 4))).closes(OfflineRecognizer::release)
            hebrew = OnlineRecognizer(config = OnlineRecognizerConfig(modelConfig = OnlineModelConfig(transducer = OnlineTransducerModelConfig(
                encoder = path("he-encoder.onnx"), decoder = path("he-decoder.onnx"), joiner = path("he-joiner.onnx")),
                tokens = path("he-tokens.txt"), modelType = "zipformer2", numThreads = 4), decodingMethod = "modified_beam_search")).closes(OnlineRecognizer::release)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    /** Waits for one sentence and returns its sound, or null when there was none. [read] fills all of its array, or fails. */
    fun sentence(read: (ShortArray) -> Boolean, wanted: () -> Boolean, began: () -> Unit, loud: (Float) -> Unit): FloatArray? {
        speech.clear()
        speech.reset()
        val all = FloatArray(LONGEST)
        val raw = ShortArray(PART)
        var size = 0
        var talking = false
        while (speech.empty()) {
            if (!wanted()) return null
            if (!read(raw)) if (wanted()) throw java.io.IOException() else return null
            val part = FloatArray(PART) { raw[it] / 32_768f }
            part.copyInto(all, size)
            size += PART
            loud(((20 * log10(sqrt(part.sumOf { (it * it).toDouble() } / PART).coerceAtLeast(1e-6)) + 55) / 40).toFloat().coerceIn(0f, 1f))
            speech.acceptWaveform(part)
            if (!talking && speech.isSpeechDetected()) { talking = true; began() }
            if (!talking && size >= SILENCE) return null
            // It was too short to be a word.
            if (talking && !speech.isSpeechDetected() && speech.empty()) return null
            if (size + PART > LONGEST) { speech.flush(); break }
        }
        if (speech.empty()) return null
        val found = speech.front()
        val start = found.start.toInt()
        return all.copyOfRange((start - BEFORE).coerceAtLeast(0), (start + found.samples.size).coerceAtMost(size))
    }

    /** A code such as "en". Short sentences are often mistaken for a language nearby. See [Voices.heard]. */
    fun language(sound: FloatArray): String = languages.createStream().let { stream ->
        try {
            stream.acceptWaveform(sound, RATE)
            languages.compute(stream)
        } finally { stream.release() }
    }

    fun write(sound: FloatArray, language: String): String = if (language == "he") hebrew.createStream().let { stream ->
        try {
            stream.acceptWaveform(sound, RATE)
            stream.acceptWaveform(AFTER, RATE)
            stream.inputFinished()
            while (hebrew.isReady(stream)) hebrew.decode(stream)
            hebrew.getResult(stream).text.trim()
        } finally { stream.release() }
    } else english.createStream().let { stream ->
        try {
            stream.acceptWaveform(sound, RATE)
            english.decode(stream)
            english.getResult(stream).text.trim()
        } finally { stream.release() }
    }

    override fun close() = closing.asReversed().forEach { it() }.also { closing.clear() }
}
