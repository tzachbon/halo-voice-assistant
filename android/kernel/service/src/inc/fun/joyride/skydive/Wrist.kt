package inc.`fun`.joyride.skydive

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The watch that a session came from. It holds the call with GPT-Live itself, and shows what Halo says and asks. Only text goes over this
 * connection. Everything but reading and writing runs on the main thread.
 */
internal class Wrist(private val from: InputStream, private val to: OutputStream,
    /** Whether the user still wants a watch to start Halo. */
    val allowed: () -> Boolean = { true }) : CallLine {
    /** What the session does with what comes from the watch. */
    interface Host {
        /** A tap on Halo's question. */
        fun tapped(yes: Boolean)
        fun mute(on: Boolean)
        /** The button was held again. */
        fun again()
        fun over(reason: String?)
        /** Its microphone hears a voice, or that voice is over. */
        fun voice(on: Boolean)
        /** Whether something that was [due] then has to wait for the user's words. */
        fun talking(due: Long): Boolean
    }

    companion object {
        private const val PING_MS = 5_000L
        /** Without a word from the other side for this long, the session is over there and here. */
        const val LOST_MS = 15_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "Halo-wrist") }
    private var host: Host? = null
    private var events: CallLine.Events? = null
    private val offer = CompletableDeferred<String>()
    private var heard = SystemClock.uptimeMillis()
    private var pings = 0
    private var card = 0
    private var closed = false

    /** Whether the watch has a PIN or pattern and is unlocked on the user's wrist. Only then is it surely the user. */
    var secure = false
        private set

    val barrier = Barrier(SystemClock::uptimeMillis, { ms, run -> main.postDelayed({ if (!closed) run() }, ms) }, { tell("ping") { put("n", it) } }) { host?.talking(it) == true }

    private val beat = object : Runnable {
        override fun run() {
            if (closed) return
            if (SystemClock.uptimeMillis() - heard >= LOST_MS) return lose()
            // Below zero, so it is never taken for a question of the barrier.
            tell("ping") { put("n", --pings) }
            main.postDelayed(this, PING_MS)
        }
    }

    /** Reads the first message, on another thread. False when the watch can't be used, and then it already knows why. */
    fun greet(): Boolean {
        val hello = try { Frames.read(from) } catch (_: IOException) { null }
        if (hello?.optString("type") != "hello") { refuse(""); return false }
        if (hello.optInt("v") != Frames.VERSION) { refuse("Update Halo on your phone and your watch."); return false }
        secure = hello.optBoolean("secure")
        return true
    }

    /** Ends it before a session began. */
    fun refuse(reason: String) { main.post { finish(reason) } }

    /** The session begins. */
    fun begin(host: Host, events: CallLine.Events) {
        this.host = host
        this.events = events
        heard = SystemClock.uptimeMillis()
        beat.run()
        Thread({
            try {
                while (true) {
                    val message = Frames.read(from) ?: break
                    main.post { if (!closed) take(message) }
                }
            } catch (_: IOException) {}
            main.post(::lose)
        }, "Halo-wrist-read").start()
    }

    private fun take(message: JSONObject) {
        heard = SystemClock.uptimeMillis()
        val host = host ?: return
        when (message.optString("type")) {
            "offer" -> offer.complete(message.optString("sdp"))
            "open" -> events?.opened()
            "event" -> events?.event(message.optString("data"))
            "lost" -> events?.lost()
            // The card could be another one by now.
            "answer" -> if (card != 0 && message.optInt("card") == card) host.tapped(message.optBoolean("yes"))
            "voice" -> host.voice(message.optBoolean("on"))
            "mute" -> host.mute(message.optBoolean("on"))
            "again" -> host.again()
            "stop" -> host.over(null)
            // The words of the call take one more turn of this thread. This must not overtake a "no" among them.
            "pong" -> main.post { if (!closed) answered(message.optInt("n"), message.optBoolean("secure")) }
        }
    }

    private fun answered(n: Int, now: Boolean) {
        val was = secure
        // One that began without a PIN stays a stranger's until the next session.
        secure = was && now
        // Without a PIN, nothing asks to go out.
        barrier.answered(n, secure)
        // It was taken off or locked, and someone else could have it now.
        if (was && !now) host?.over("The watch is locked")
    }

    private fun lose() {
        if (closed) return
        barrier.close()
        host?.over("The connection to the watch broke") ?: finish("")
    }

    private fun tell(type: String, fill: JSONObject.() -> Unit = {}) {
        val message = JSONObject().put("type", type).apply(fill)
        try {
            writer.execute { try { Frames.write(to, message) } catch (_: IOException) { main.post(::lose) } }
        } catch (_: RejectedExecutionException) {}
    }

    fun state(name: String) = tell("state") { put("name", name) }
    fun line(text: String) = tell("line") { put("text", text) }
    private var cards = 0
    /** Shows a question, or takes the last one away. */
    fun ask(next: Card?, language: String) {
        if (card != 0) tell("closed") { put("id", card) }
        card = 0
        if (next == null) return
        card = ++cards
        tell("card") {
            put("id", card).put("title", next.title.words(language).text).put("place", next.place).put("text", next.text)
                .put("yes", next.yes.words(language).text).put("no", next.no.words(language).text)
        }
    }

    override suspend fun offer() = offer.await()
    override suspend fun answer(sdp: String) = tell("sdp") { put("sdp", sdp) }
    override fun send(event: JSONObject) = tell("send") { put("data", event.toString()) }
    private var sounds: Pair<Boolean, Boolean>? = null
    override fun sound(mic: Boolean, speaker: Boolean) {
        if (sounds == mic to speaker) return
        sounds = mic to speaker
        tell("sound") { put("mic", mic).put("speaker", speaker) }
    }
    /** The session ends it, because the watch also has to learn why. */
    override fun close() {}

    /** The session is over. The watch shows [reason]. */
    fun finish(reason: String) {
        if (closed) return
        barrier.close()
        tell("end") { put("reason", reason) }
        closed = true
        host = null
        offer.cancel()
        main.removeCallbacks(beat)
        writer.execute {
            runCatching { to.close() }
            runCatching { from.close() }
        }
        writer.shutdown()
    }
}
