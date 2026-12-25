package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Frames
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class FramesTest {
    private fun bytes(vararg all: JSONObject) = ByteArrayOutputStream().also { to -> all.forEach { Frames.write(to, it) } }.toByteArray()
    private fun refused(data: ByteArray) = assertThrows(IOException::class.java) { Frames.read(ByteArrayInputStream(data)) }
    private fun sized(size: Int, body: String) = byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()) + body.toByteArray()

    @Test fun messagesArriveInOrderAndWhole() {
        val lines = listOf("I'm late", "אני מאחרת", "👍🏽 5 < 6\n\"yes\"")
        val from = ByteArrayInputStream(bytes(*lines.map { JSONObject().put("type", "line").put("text", it) }.toTypedArray()))
        for (line in lines) assertEquals(line, Frames.read(from)!!.getString("text"))
        assertNull(Frames.read(from))
    }

    @Test fun aSlowStreamChangesNothing() {
        val data = ByteArrayInputStream(bytes(JSONObject().put("type", "line").put("text", "שלום Dana")))
        val slow = object : InputStream() {
            override fun read() = data.read()
            override fun read(into: ByteArray, at: Int, size: Int) = data.read(into, at, minOf(size, 1))
        }
        assertEquals("שלום Dana", Frames.read(slow)!!.getString("text"))
    }

    @Test fun aMessageThatEndsEarlyIsRefused() {
        val whole = bytes(JSONObject().put("type", "stop"))
        for (size in 1 until whole.size) refused(whole.copyOf(size))
    }

    @Test fun whatIsNoMessageIsRefused() {
        refused(sized(5, "hello"))
        refused(sized(0, ""))
        refused(sized(-1, ""))
        // Nothing this long is read, however much of it there is.
        refused(sized(131_073, "{}"))
        assertThrows(IOException::class.java) { bytes(JSONObject().put("text", "x".repeat(131_072))) }
    }
}
