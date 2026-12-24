package inc.`fun`.joyride.skydive

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import inc.`fun`.joyride.ServerSettings
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Reads text aloud with the user's own server, through the same request that OpenAI's /audio/speech uses. */
internal class ServerVoice(private val settings: ServerSettings, private val attributes: AudioAttributes) {
    /** The key, the model, the voice or the format is wrong, so asking again does not help. */
    class Refused(val status: Int) : IOException()

    companion object {
        const val RATE = 24_000

        fun body(settings: ServerSettings, text: String, speed: Float) = body(settings.model, settings.voice, text, speed)
        fun body(model: String, voice: String, text: String, speed: Float): String = JSONObject().put("model", model).put("voice", voice)
            .put("input", text).put("speed", speed.coerceIn(.25f, 4f).toDouble()).put("response_format", "pcm").toString()

        /** An error page, or a format that was not asked for, would play as noise and count as read aloud. */
        // audio/L16 is not here, because its bytes come in the other order.
        fun isSound(type: String?): Boolean {
            val parts = type.orEmpty().lowercase().split(';').map(String::trim)
            return parts[0] in setOf("audio/pcm", "audio/x-pcm", "audio/raw", "application/octet-stream", "binary/octet-stream") &&
                parts.none { it.startsWith("rate=") && it != "rate=$RATE" || it.startsWith("channels=") && it != "channels=1" }
        }

        /** Hands over whole 16-bit samples, although the network can split one. Returns how many bytes there were. */
        fun pump(from: InputStream, wanted: () -> Boolean, play: (ByteArray, Int) -> Unit): Int {
            val buffer = ByteArray(8_192)
            var kept = 0
            var total = 0
            while (wanted()) {
                val read = from.read(buffer, kept, buffer.size - kept)
                if (read < 0) break
                val size = kept + read
                val whole = size and 1.inv()
                if (whole > 0) play(buffer, whole)
                total += whole
                kept = size - whole
                if (kept == 1) buffer[0] = buffer[whole]
            }
            return total
        }
    }

    /** One text being read. [halt] can come from another thread at any time. */
    private class Reading {
        @Volatile var wanted = true
        @Volatile var link: HttpsURLConnection? = null
        fun halt() {
            wanted = false
            // Closing the connection can block, and this runs on the main thread.
            Thread { link?.disconnect() }.start()
        }
    }

    private var current: Reading? = null

    /** The callbacks run on another thread. None of them runs after [stop]. */
    fun speak(text: String, speed: Float, started: () -> Unit, done: () -> Unit, failed: (Exception) -> Unit) {
        stop()
        val reading = Reading().also { current = it }
        Thread({
            try {
                read(reading, text, speed) { if (reading.wanted) started() }
                if (reading.wanted) done()
            } catch (e: Exception) {
                if (reading.wanted) failed(e)
            }
        }, "Halo-server-voice").start()
    }

    fun stop() {
        current?.halt()
        current = null
    }

    private fun read(reading: Reading, text: String, speed: Float, started: () -> Unit) {
        val request = URL("${settings.address}/audio/speech").openConnection() as HttpsURLConnection
        reading.link = request
        var track: AudioTrack? = null
        try {
            // A redirect could carry the key and the text to another host.
            request.instanceFollowRedirects = false
            request.connectTimeout = 3_000
            request.readTimeout = 10_000
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type", "application/json")
            settings.key().let { if (it.isNotEmpty()) request.setRequestProperty("Authorization", "Bearer $it") }
            val bytes = body(settings, text, speed).toByteArray()
            request.setFixedLengthStreamingMode(bytes.size)
            if (!reading.wanted) return
            request.outputStream.use { it.write(bytes) }
            val status = request.responseCode
            // A busy or slow server can still read the next line.
            if (status in 400..499 && status != 408 && status != 429 || status == 200 && !isSound(request.contentType)) throw Refused(status)
            if (status != 200) throw IOException()
            val sound = AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(RATE).build().also { track = it }
            fun play(data: ByteArray, size: Int) {
                // Small steps, so a stop is heard at once.
                var at = 0
                while (at < size && reading.wanted) {
                    val wrote = sound.write(data, at, minOf(size - at, 2_400))
                    if (wrote <= 0) throw IOException()
                    at += wrote
                }
            }
            var begun = false
            val total = request.inputStream.use { from ->
                pump(from, { reading.wanted }) { data, size ->
                    if (!begun) {
                        begun = true
                        sound.play()
                        started()
                    }
                    play(data, size)
                }
            }
            if (!reading.wanted) return
            if (total == 0) throw IOException()
            // Silence that fills the buffer fits only once all of the speech has left it. It also starts a text shorter than the buffer.
            play(ByteArray(sound.bufferSizeInFrames * 2), sound.bufferSizeInFrames * 2)
        } finally {
            track?.run {
                runCatching { pause(); flush() }
                release()
            }
            request.disconnect()
        }
    }
}
