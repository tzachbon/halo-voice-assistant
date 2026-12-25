package inc.`fun`.joyride.skydive

import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/** The messages between the phone and the watch: a length of four bytes, then JSON. Whatever breaks that ends the session. */
internal object Frames {
    /** Both apps must speak the same version. */
    const val VERSION = 1
    private const val LIMIT = 131_072

    /** In one piece, so messages from two threads can't mix. */
    fun write(to: OutputStream, message: JSONObject) {
        val body = message.toString().toByteArray()
        if (body.size > LIMIT) throw IOException("Oversized message")
        val frame = ByteBuffer.allocate(4 + body.size).putInt(body.size).put(body).array()
        synchronized(to) {
            to.write(frame)
            // The stream between the devices keeps small messages back otherwise.
            to.flush()
        }
    }

    /** The next message, or null at the end of the stream. Blocks. */
    fun read(from: InputStream): JSONObject? {
        val first = from.read()
        if (first < 0) return null
        val data = DataInputStream(from)
        try {
            val size = (first shl 24) or (data.readUnsignedByte() shl 16) or (data.readUnsignedByte() shl 8) or data.readUnsignedByte()
            if (size !in 2..LIMIT) throw IOException("Unreadable message")
            val body = ByteArray(size).also(data::readFully)
            return JSONObject(String(body))
        } catch (_: EOFException) { throw IOException("The message ended early") }
        catch (_: JSONException) { throw IOException("Unreadable message") }
    }
}
