package inc.`fun`.joyride.skydive

/**
 * GPT-Live says up to 2.4 seconds late that the user talks, and the microphone knows it at once. So nothing goes out until the service
 * had time to report a voice, because it can be a "no, wait". A voice that it never reports was a noise, or Halo's own.
 * ponytail: a "no" that begins during another sound, such as music, or right after it has no beginning of its own, so it counts only once it is reported.
 */
internal class Unreported(private val now: () -> Long) {
    companion object {
        const val REPORT_MS = 3_000L
        // It is never reported sooner than this, so a report then is about an earlier voice.
        const val SOONEST_MS = 600L
        // One noise after another holds nothing up for longer than this after it was due.
        const val LONGEST_MS = 10_000L
        // Closer together, it is one voice.
        private const val APART_MS = 600L
    }
    // When each voice began that can still be reported.
    private val voices = ArrayDeque<Long>()
    // When the last report came.
    private var heard = 0L
    /** How long something still has to wait that was [due] then. */
    fun left(due: Long) = voices.lastOrNull()?.let { maxOf(0L, minOf(it + REPORT_MS, maxOf(due, heard) + LONGEST_MS) - now()) } ?: 0L
    private fun forget() { voices.removeAll { now() - it >= REPORT_MS } }
    fun begins() {
        forget()
        if (voices.isEmpty() || now() - voices.last() >= APART_MS) voices.add(now())
    }
    /** It is about the oldest voice. After "yes" and then "no, wait", the report of the yes says nothing about the no. */
    fun reported() {
        heard = now()
        forget()
        if (voices.isNotEmpty() && now() - voices.first() >= SOONEST_MS) voices.removeFirst()
    }
}

/** Calls and messages run one at a time, with time left to cancel. A call has to be read aloud first. A text also runs when that went wrong, because the user said yes to it. */
internal class SpokenActions(
    private val now: () -> Long,
    private val at: (Long, () -> Unit) -> Unit,
    private val drop: () -> Unit,
    /** Reads a line aloud, then says whether all of it was read. */
    private val speak: (Line, (Boolean) -> Unit) -> Unit,
    private val speaking: () -> Boolean,
    /** Said instead of running an action that could not be read aloud. */
    private val refusal: Line,
    /** How long something that was due at that time has to wait for the words of a voice that nobody has reported yet. */
    private val unknown: (Long) -> Long = { 0L }
) {
    companion object {
        const val CANCEL_MS = 2_500L
        private const val REPEAT_MS = 10_000L
    }

    private class Waiting(val key: Any, val line: Line, val agreed: Boolean = false, val action: () -> Unit) { var due: Long? = null }

    private val queue = ArrayDeque<Waiting>()
    private val ran = mutableMapOf<Any, Long>()

    private class Held(val reply: Boolean, val speak: () -> Unit)
    private val held = ArrayDeque<Held>()
    // A result is being read. It is said only once, so an answer must not replace it.
    private var telling = false
    // The first announcement waits for that result.
    private var deferred = false

    /** Nothing else may talk over an announcement. */
    val pending get() = queue.isNotEmpty()
    /** What is announced now. */
    val next get() = queue.firstOrNull()?.key

    private var talking = false
    private var due: Waiting? = null

    /** While the user talks, nothing runs. What was due then runs after it, unless they cancelled it. */
    fun talking(on: Boolean) {
        talking = on
        if (!on) due?.let { due = null; run(it) }
    }

    /** A repeat of the same request is ignored, so one instruction never sends twice. [agreed]: the user already said yes to exactly this, so [line] is only news. */
    fun add(key: Any, line: Line, agreed: Boolean = false, action: () -> Unit) {
        ran.values.removeAll { now() >= it + REPEAT_MS }
        if (key in ran || queue.any { it.key == key }) return
        queue.add(Waiting(key, line, agreed, action))
        if (queue.size == 1) announce()
    }

    private fun announce() {
        deferred = telling && speaking()
        if (deferred) return
        telling = false
        val next = queue.first()
        speak(next.line) { read ->
            if (queue.firstOrNull() === next) {
                if (read || next.agreed) at(now() + CANCEL_MS) { run(next) } else refuse()
            }
        }
    }

    /** Takes the place of the dropped action, so the next announcement waits for it. */
    private fun refuse() {
        val notice = Waiting(Any(), refusal) {}
        queue[0] = notice
        speak(refusal) {
            if (queue.firstOrNull() === notice) {
                queue.removeFirst()
                proceed()
            }
        }
    }

    private fun proceed() { if (pending) announce() else resume() }

    /** An answer speaks at once, or after announcements and results. Only the newest is kept. */
    fun reply(text: String, speak: () -> Unit) {
        // Drawing and clearing marks come without text.
        if (text.isBlank()) return
        held.removeAll { it.reply }
        if (pending || (telling && speaking())) held.add(Held(true, speak)) else {
            telling = false
            speak()
        }
    }

    /** A result never cuts off an answer or an announcement. */
    fun result(speak: () -> Unit) {
        held.add(Held(false, speak))
        resume()
    }

    /** Something urgent, such as "Cancelled", replaces anything but a result. */
    fun urgent(speak: () -> Unit) { if (telling && speaking()) result(speak) else speak() }

    /** Call this when the speaker falls silent. */
    fun idle() {
        if (speaking()) return
        telling = false
        if (deferred) announce() else resume()
        settle()
    }

    private val results = mutableSetOf<Any>()

    /** A message was handed to Android. Call the returned function once its result is known, or no longer expected. */
    fun sending(): () -> Unit {
        val mine = Any().also(results::add)
        return { if (results.remove(mine)) settle() }
    }
    private var last: (() -> Unit)? = null

    /** Runs [then] once nothing is waiting or being read. With [sent], also not before the results of messages are known. */
    fun afterwards(sent: Boolean = true, then: () -> Unit) {
        if (!sent) results.clear()
        last = then
        settle()
    }

    /** Forgets what [afterwards] was going to run. */
    fun stay() { last = null }

    private fun settle() { if (!pending && results.isEmpty() && held.isEmpty() && !speaking()) last.also { last = null }?.invoke() }

    private fun resume() {
        while (!pending && !speaking() && held.isNotEmpty()) {
            val next = held.removeFirst()
            telling = !next.reply
            next.speak()
        }
    }

    private fun run(next: Waiting) {
        if (queue.firstOrNull() !== next) return
        val since = next.due ?: now().also { next.due = it }
        if (talking) { due = next; return }
        val wait = unknown(since)
        if (wait > 0) return at(now() + wait) { run(next) }
        ran[next.key] = now()
        queue.removeFirst()
        next.action()
        proceed()
        settle()
    }

    /** False when there was nothing to cancel. */
    fun cancel(): Boolean {
        if (!pending) return false
        drop()
        queue.clear()
        due = null
        deferred = false
        return true
    }
}
