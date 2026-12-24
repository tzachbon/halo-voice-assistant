package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.ServerSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.InputStream

class ServerVoiceTest {
    /** A network stream that hands over the given numbers of bytes. */
    private fun stream(data: ByteArray, vararg sizes: Int) = object : InputStream() {
        private var at = 0
        private var next = 0
        override fun read() = throw AssertionError()
        override fun read(to: ByteArray, offset: Int, length: Int): Int {
            if (at == data.size) return -1
            val size = minOf(sizes[next++ % sizes.size], length, data.size - at)
            data.copyInto(to, offset, at, at + size)
            at += size
            return size
        }
    }

    @Test fun aSampleSplitByTheNetworkStaysWhole() {
        val data = ByteArray(1_000) { it.toByte() }
        for (sizes in listOf(intArrayOf(1), intArrayOf(3), intArrayOf(7, 2, 1), intArrayOf(5_000))) {
            val played = mutableListOf<Byte>()
            val total = ServerVoice.pump(stream(data, *sizes), { true }) { bytes, size ->
                assertEquals(0, size % 2)
                played.addAll(bytes.take(size))
            }
            assertEquals(1_000, total)
            assertArrayEquals(data, played.toByteArray())
        }
        // Half a sample at the end is not sound.
        assertEquals(2, ServerVoice.pump(stream(ByteArray(3), 3), { true }) { _, _ -> })
        assertEquals(0, ServerVoice.pump(stream(ByteArray(0), 1), { true }) { _, _ -> })
    }

    @Test fun onlySoundIsPlayed() {
        for (type in listOf("audio/pcm", "audio/pcm;rate=24000", "application/octet-stream")) assertTrue(type, ServerVoice.isSound(type))
        for (type in listOf(null, "text/html; charset=utf-8", "application/json", "audio/mpeg", "audio/wav", "audio/adpcm", "audio/pcm;rate=16000", "audio/L16", "audio/L16;rate=24000")) assertFalse(ServerVoice.isSound(type))
    }

    @Test fun nothingPlaysAfterAStop() {
        var parts = 0
        ServerVoice.pump(stream(ByteArray(100), 10), { parts < 2 }) { _, _ -> parts++ }
        assertEquals(2, parts)
    }

    @Test fun theRequestIsTheOneOpenAiUses() {
        val body = JSONObject(ServerVoice.body("kokoro", "af_heart", "Hey \"Dana\"", 1.3f))
        assertEquals(listOf("kokoro", "af_heart", "Hey \"Dana\"", "pcm"), listOf("model", "voice", "input", "response_format").map(body::getString))
        assertEquals(1.3, body.getDouble("speed"), .001)
        assertEquals("https://example.com/v1", ServerSettings.clean("https://example.com/v1/audio/speech"))
    }
}
