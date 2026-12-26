package inc.`fun`.joyride.skydive

/**
 * GPT-Live says up to 2.4 seconds late that the user talks, and the microphone knows it at once. So nothing goes out until the service
 * had time to report a voice, because it can be a "no, wait". A report ends no wait, because nobody knows which voice it is about.
 * ponytail: a "no" that begins during another sound, such as music, or right after it has no beginning of its own, so it counts only once it is reported.
 */
internal class Unreported(/** Whether words of the user are still on their way. */ private val overdue: () -> Boolean = { false }, private val now: () -> Long) {
    companion object {
        const val REPORT_MS = 3_000L
        // One noise after another holds nothing up for longer than this after it was due.
        const val LONGEST_MS = 10_000L
        // A shorter silence belongs to the same sound.
        const val PAUSE_MS = 600L
    }
    // The watch says only when a voice begins and when it is over, so in between it sounds all the time.
    private var on = false
    // When the last voice began or a sentence had its last sound, when the last sound was, and when the last report came.
    private var began = -REPORT_MS
    private var sounded = -REPORT_MS
        get() = if (on) now() else field
    private var heard = 0L
    /**
     * How long something still has to wait that was [due] then. A sound around that time can be a "no" that came too soon after another one,
     * such as Halo's own voice, to have a beginning. Later ones need a beginning, because music would hold everything up.
     */
    fun left(due: Long): Long {
        val voice = maxOf(began, minOf(sounded, due + PAUSE_MS)) + REPORT_MS
        return maxOf(if (overdue()) PAUSE_MS else 0L, (if (lost(due)) voice else minOf(voice, end(due))) - now())
    }
    private fun end(due: Long) = maxOf(due, heard) + LONGEST_MS
    /**
     * The longest wait is over, and another voice began so late that nobody had time to report it. It can be a "no", so what was [due] then
     * must not happen any more. One long sound has no new beginning.
     */
    fun lost(due: Long) = now() >= end(due) && began + REPORT_MS > now()
    /** The microphone hears something. */
    fun sounds() {
        if (now() - sounded > PAUSE_MS) began = now()
        sounded = now()
    }
    /** The same from the watch. It says that a voice is over [PAUSE_MS] after the last sound. */
    fun voice(on: Boolean) {
        if (on == this.on) return
        this.on = on
        if (on) began = now() else sounded = now() - PAUSE_MS
    }
    /** A sentence is over. Its last sound can belong to the next one already, such as "yes" and right after it "no". */
    fun ended() { began = maxOf(began, sounded) }
    /** The noises before it are over, so the next voice has its whole time again. */
    fun reported() { heard = now() }
}

/** Calls and messages run one at a time, with time left to cancel. A call has to be read aloud first. A text also runs when that went wrong, because the user said yes to it. */
internal class SpokenActions(
    private val now: () -> Long,
    private val at: (Long, () -> Unit) -> Unit,
    private val drop: () -> Unit,
    /** Reads a line aloud, then says whether all of it was read. It says so again when more words follow. */
    private val speak: (Line, (Boolean) -> Unit) -> Unit,
    private val speaking: () -> Boolean,
    /** Said instead of running an action that could not be read aloud. */
    private val refusal: Line,
    /** How long something that was due at that time has to wait for the words of a voice that nobody has reported yet. */
    private val unknown: (Long) -> Long = { 0L },
    /** Whether something that was due at that time must not run any more, because nobody will know what was heard. */
    private val lost: (Long) -> Boolean = { false },
    /** The last check before an action runs, for a user whose words can still be on their way. It learns when that was due and whether the action is still wanted. */
    private val pass: ((due: Long, wanted: () -> Boolean, done: (Boolean) -> Unit) -> Unit)? = null
) {
    companion object {
        const val CANCEL_MS = 2_500L
        private const val REPEAT_MS = 10_000L
    }

    private class Waiting(val key: Any, val line: Line, val agreed: Boolean = false, val action: () -> Unit) {
        var due: Long? = null
        var audioUntil = 0L
        // Changes with every new time to run, so an older one is over.
        var turn = 0
    }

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

    /** The reading deadline or turn.done can arrive while the last words are still playing. */
    fun announcementText() { queue.firstOrNull()?.audioUntil = now() + LiveTurns.TAIL_MS }

    private fun announce() {
        deferred = telling && speaking()
        if (deferred) return
        telling = false
        val next = queue.first()
        speak(next.line) { read ->
            if (queue.firstOrNull() === next) {
                // More words can follow what sounded like all of it. The time to cancel begins after the last ones.
                if (read || next.agreed) {
                    next.due = null
                    if (due === next) due = null
                    // Further callbacks arrive with the transcript, ahead of its sound.
                    val audio = if (next.turn > 0) LiveTurns.TAIL_MS else (next.audioUntil - now()).coerceAtLeast(0L)
                    soon(next, CANCEL_MS + audio)
                } else refuse()
            }
        }
    }

    private fun soon(next: Waiting, ms: Long) {
        val mine = ++next.turn
        at(now() + ms) { if (next.turn == mine) run(next) }
    }

    /** Takes the place of the dropped action, so the next announcement waits for it. */
    private fun refuse(line: Line = refusal) {
        val notice = Waiting(Any(), line) {}
        queue[0] = notice
        speak(line) {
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

    private fun run(next: Waiting, passed: Boolean = false) {
        if (queue.firstOrNull() !== next) return
        val since = next.due ?: now().also { next.due = it }
        if (talking) { due = next; return }
        if (lost(since)) return refuse(Phrases.tooNoisy)
        val wait = unknown(since)
        if (wait > 0) return soon(next, wait)
        if (pass != null && !passed) {
            // It stays the first in the queue, so a no still finds it there. When more words follow, this answer came too early.
            val mine = ++next.turn
            val wanted = { queue.firstOrNull() === next && next.turn == mine }
            return pass(since, wanted) { ok -> if (wanted()) if (ok) run(next, passed = true) else refuse(if (lost(since)) Phrases.tooNoisy else Phrases.watchSilent) }
        }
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
