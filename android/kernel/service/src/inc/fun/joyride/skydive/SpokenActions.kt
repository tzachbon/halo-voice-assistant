package inc.`fun`.joyride.skydive

/** Calls and messages run only after they were read aloud, one at a time, with time left to cancel. */
internal class SpokenActions(
    private val now: () -> Long,
    private val at: (Long, () -> Unit) -> Unit,
    private val drop: () -> Unit,
    /** Reads a line aloud, then says whether all of it was read. */
    private val speak: (Line, (Boolean) -> Unit) -> Unit,
    private val speaking: () -> Boolean,
    /** Said instead of running an action that could not be read aloud. */
    private val refusal: Line
) {
    companion object {
        const val CANCEL_MS = 2_500L
        private const val REPEAT_MS = 10_000L
    }

    private class Waiting(val key: Any, val line: Line, val action: () -> Unit)

    private val queue = ArrayDeque<Waiting>()
    private val ran = mutableMapOf<Any, Long>()

    private class Held(val reply: Boolean, val keep: Boolean = false, val speak: () -> Unit)
    private val held = ArrayDeque<Held>()
    // A result is being read. It is said only once, so an answer must not replace it.
    private var telling = false
    // The first announcement waits for that result.
    private var deferred = false

    /** Nothing else may talk over an announcement. */
    val pending get() = queue.isNotEmpty()
    /** What is announced now. */
    val next get() = queue.firstOrNull()?.key

    // One for each sentence of the user that nobody has dealt with yet.
    private val sentences = mutableSetOf<Any>()
    private var due: Waiting? = null
    /** Whether the user is saying something, or Halo doesn't know yet what to do with it. */
    val unsettled get() = sentences.isNotEmpty()

    /**
     * Counts one sentence of the user. While there is any, nothing runs. What was due then runs after the last one, unless a sentence
     * cancelled it. Call the returned function once the sentence was dealt with. Only the first call counts.
     */
    fun talking(): () -> Unit {
        val mine = Any().also(sentences::add)
        return { if (sentences.remove(mine) && !unsettled) due?.let { due = null; run(it) } }
    }

    /** A repeat of the same request is ignored, so one instruction never sends twice. */
    fun add(key: Any, line: Line, action: () -> Unit) {
        ran.values.removeAll { now() >= it + REPEAT_MS }
        if (key in ran || queue.any { it.key == key }) return
        queue.add(Waiting(key, line, action))
        if (queue.size == 1) announce()
    }

    private fun announce() {
        deferred = telling && speaking()
        if (deferred) return
        telling = false
        val next = queue.first()
        speak(next.line) { read ->
            if (queue.firstOrNull() === next) {
                if (read) at(now() + CANCEL_MS) { run(next) } else refuse()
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
        if (pending || (telling && speaking())) held.add(Held(true, speak = speak)) else {
            telling = false
            speak()
        }
    }

    /** A result never cuts off an answer or an announcement. With [keep], the user hears it also after a stop, because it has happened. */
    fun result(keep: Boolean = false, speak: () -> Unit) {
        held.add(Held(false, keep, speak))
        resume()
    }

    /** Something urgent, such as "Cancelled", replaces anything but a result. */
    fun urgent(speak: () -> Unit) { if (telling && speaking()) result(speak = speak) else speak() }

    /** Forgets what waits to be said, unless it has to be heard. What is announced needs [cancel]. */
    fun hush() { held.removeAll { !it.keep } }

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
        if (unsettled) { due = next; return }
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
