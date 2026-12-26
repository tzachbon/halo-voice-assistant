package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Names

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

/**
 * Decides when Halo says what, one line after the other. Calls and messages run one at a time, with time left to cancel. A call has to
 * be read aloud first. A text also runs when that went wrong, because the user said yes to it.
 */
internal class SpokenActions(
    private val now: () -> Long,
    private val at: (Long, () -> Unit) -> Unit,
    private val drop: () -> Unit,
    /** Reads a line aloud, then says whether all of it was read. It says so again when more words follow. */
    private val speak: (Line, (Boolean) -> Unit) -> Unit,
    private val speaking: () -> Boolean,
    /** Said instead of running an action that could not be read aloud. */
    private val refusal: Line,
    /** Whether a new line ends the one that is being read. ChatGPT's voice can't be stopped, so there each line waits. */
    private val cuts: () -> Boolean = { true },
    /** Whether a card is open, or Halo is doing what the user agreed to there. Then only its own lines are said. */
    private val asks: () -> Boolean = { false },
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
        // Told to read more at once, ChatGPT's voice tells its own short version.
        private const val PIECE = 400
        // In characters. That is about three and a half minutes, and Android's voice takes no more than 4,000 at once.
        private const val PART = 3_000
        // Not after "3 p.m." in the middle of a sentence.
        private val end = Regex("(?<=[.!?\u2026][\"\u201d\u2019)]{0,2})\\s+(?=\\P{Ll})")

        private fun sentences(text: String) = text.trim().split(end).filter(String::isNotBlank)

        /** Parts of whole sentences for a voice that can't read everything at once. A longer sentence is a part of its own. */
        fun pieces(text: String) = split(text) { it.toByteArray().size <= PIECE }
        /** What Halo says before it asks whether to go on. */
        fun parts(text: String) = if (text.length <= PART) listOf(text) else split(text) { it.length <= PART }

        private fun split(text: String, fits: (String) -> Boolean): List<String> {
            val all = mutableListOf<String>()
            for (next in sentences(text.replace(Regex("\\s+"), " "))) {
                val longer = all.lastOrNull()?.let { "$it $next" }
                if (longer != null && fits(longer)) all[all.lastIndex] = longer else all.add(next)
            }
            return all
        }

        /** Where [words] end in [said] after [from], also when they were said in two parts, such as before and after an interruption. Else -1. */
        private fun find(words: List<String>, said: List<String>, from: Int): Int {
            fun at(part: List<String>, from: Int) = (from..said.size - part.size).firstOrNull { said.subList(it, it + part.size) == part } ?: -1
            at(words, from).let { if (it >= 0) return it + words.size }
            for (cut in words.size - 1 downTo 1) {
                val first = at(words.subList(0, cut), from)
                val second = if (first < 0) -1 else at(words.subList(cut, words.size), first + cut)
                if (second >= 0) return second + words.size - cut
            }
            return -1
        }
    }

    private class Waiting(val key: Any, val line: Line, val agreed: Boolean = false, val goes: () -> Boolean = { true }, val action: () -> Unit) {
        var due: Long? = null
        var audioUntil = 0L
        // Changes with every new time to run, so an older one is over.
        var turn = 0
    }

    private val queue = ArrayDeque<Waiting>()
    private val ran = mutableMapOf<Any, Long>()

    /** [answer] is there when it is one. A line of a card's [own] is said while that is open, and one for [after] when nobody is in the middle of something. */
    private class Held(val answer: Answer? = null, val keep: Boolean = false, val own: Boolean = false, val after: Boolean = false, val speak: () -> Unit = {})
    private val held = ArrayDeque<Held>()

    /** An answer, piece by piece. */
    private class Answer(pieces: List<String>, val then: (() -> Unit)?, val speak: (String) -> Unit) {
        val rest = ArrayDeque(pieces)
        var piece = ""
        /** What the voice said since that piece was sent. */
        val said = StringBuilder()
        /** The user said something meanwhile, so nothing more is sent unless they want it to go [on]. */
        var cut = false
        var on = false

        /** The sentences of the piece that were not said to their end, and whether the first of them was begun. */
        fun left(): Pair<List<String>, Boolean> {
            val heard = Names.words(said.toString())
            val all = sentences(piece)
            var at = 0
            var read = 0
            for ((i, sentence) in all.withIndex()) {
                val words = Names.words(sentence)
                val end = find(words, heard, at)
                // The voice goes in order, so what comes before a sentence was read too, only in other words. A short "Yes." proves nothing.
                if (end >= 0 && (i == read || words.size > 3)) { at = end; read = i + 1 }
            }
            return all.drop(read) to (at < heard.size)
        }
        /** Whether a whole sentence is left after the one that was cut. */
        val more get() = left().let { (left, begun) -> left.size + rest.sumOf { sentences(it).size } > if (begun) 1 else 0 }
    }
    // The answer that is being read. Its next piece goes out when the last one is over.
    private var answer: Answer? = null
    // The last answer asked whether to go on. A yes counts until Halo says something else.
    private var further: (() -> Unit)? = null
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
        // From the first word on, no further piece goes out.
        answer?.run { cut = true; on = false }
        return {
            if (sentences.remove(mine) && !unsettled) {
                due?.let { due = null; run(it) }
                // Nobody said that it should go on.
                if (answer?.run { cut && !on } == true) answer = null
                idle()
            }
        }
    }

    /**
     * Whether [speech] only lets an answer go on that the user interrupted. Anything else ends that answer. An open card and an announced
     * call or text need their own answer, so there it never counts. Empty when the user said nothing after all. It also answers whether
     * Halo should go on with a very long answer.
     */
    fun goOn(speech: String): Boolean {
        val free = !pending && !asks()
        answer?.takeIf { it.cut }?.let { mine ->
            mine.on = free && (speech.isBlank() || Consent.goOn(speech)) && mine.more
            if (mine.on) return true
            answer = null
            // They already heard enough of the question.
            if (mine.rest.isEmpty()) further = mine.then
        }
        // Silence is no yes, and no other answer either.
        if (speech.isBlank() && free) return false
        val next = further.also { further = null } ?: return false
        return (free && Consent.goOn(speech)).also { if (it) next() }
    }

    /** What the voice really says, so that nothing of an interrupted answer is read twice or left out. */
    fun heard(text: String) { answer?.said?.append(text) }

    /**
     * A repeat of the same request is ignored, so one instruction never sends twice. [goes] is the last check. When it says no, nothing
     * went out, so the same request is no repeat. [agreed]: the user already said yes to exactly this, so [line] is only news.
     */
    fun add(key: Any, line: Line, goes: () -> Boolean = { true }, agreed: Boolean = false, action: () -> Unit) {
        ran.values.removeAll { now() >= it + REPEAT_MS }
        if (key in ran || queue.any { it.key == key }) return
        queue.add(Waiting(key, line, agreed, goes, action))
        if (queue.size == 1) announce()
    }

    /** Whether a line that can't wait for its turn still has to wait for the one that is being read. */
    private val waits get() = speaking() && (telling || !cuts())

    /** The reading deadline or turn.done can arrive while the last words are still playing. */
    fun announcementText() { queue.firstOrNull()?.audioUntil = now() + LiveTurns.TAIL_MS }

    private fun announce() {
        // A long answer goes on only after it, so it waits for one piece at most.
        deferred = waits
        if (deferred) return
        telling = false
        further = null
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

    /**
     * An answer waits for its turn like every line. [speak] gets one of its [pieces] at a time. The last piece asks whether to go on when
     * there is something to do [then].
     */
    fun reply(text: String, pieces: List<String> = listOf(text), then: (() -> Unit)? = null, speak: (String) -> Unit) {
        // Drawing and clearing marks come without text.
        if (text.isBlank()) return
        // Nobody needs the rest of one that the user interrupted.
        if (answer?.cut == true) answer = null
        held.add(Held(Answer(pieces, then, speak)))
        resume()
    }

    /**
     * A result never cuts off an answer or an announcement. With [keep], the user hears it also after a stop, because it has happened.
     * With [own], it belongs to the open card. With [after], it also waits for the user and for all of an answer, and closes no question.
     */
    fun result(keep: Boolean = false, own: Boolean = false, after: Boolean = false, speak: () -> Unit) {
        held.add(Held(null, keep, own, after, speak))
        resume()
    }

    /** Something urgent, such as "Cancelled", replaces anything but a result. Where nothing can be replaced, it is the next one. */
    fun urgent(speak: () -> Unit) { if (waits) held.add(held.indexOfLast { it.keep } + 1, Held(own = true, speak = speak)) else speak() }

    /** Forgets what waits to be said, unless it has to be heard. What is announced needs [cancel]. */
    fun hush() {
        held.removeAll { !it.keep }
        answer = null
        further = null
    }

    /** The phone was locked. Nothing that was announced or waits may run or be said any more, and no word from before counts. */
    fun clear() {
        cancel()
        drop()
        held.clear()
        answer = null
        further = null
        telling = false
        sentences.clear()
        last = null
    }

    /** Call this when the speaker falls silent, or when a card closed. */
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

    /** Runs [then] once nothing is waiting or being read, and Halo knows what the user said last. With [sent], also not before the results of messages are known. */
    fun afterwards(sent: Boolean = true, then: () -> Unit) {
        if (!sent) results.clear()
        last = then
        settle()
    }

    /** Forgets what [afterwards] was going to run. */
    fun stay() { last = null }

    private fun settle() { if (!pending && !unsettled && results.isEmpty() && held.isEmpty() && answer == null && !speaking()) last.also { last = null }?.invoke() }

    private fun resume() {
        // The user has something else to decide now.
        if (asks()) { answer = null; further = null }
        while (!pending && !speaking()) {
            answer?.takeIf { it.rest.isEmpty() && !it.cut }?.let { further = it.then; answer = null }
            // Between two pieces of an answer the user still hears that something was sent, but no other answer.
            val next = held.firstOrNull { (it.own || !asks()) && (it.answer == null && !it.after || answer == null && !unsettled) }
            if (next == null) {
                if (answer == null || unsettled) return
            } else { held.remove(next); if (!next.after) further = null }
            telling = next != null && next.answer == null
            if (next == null) read(answer!!)
            else if (next.answer == null) next.speak()
            else read(next.answer.also { answer = it })
        }
    }

    private fun read(mine: Answer) {
        // The voice usually finishes the piece by itself after "go on". Only what is still missing is sent.
        val left = if (mine.on) mine.left().first.joinToString(" ") else ""
        mine.on = false
        mine.cut = false
        if (left.isEmpty() && mine.rest.isEmpty()) return
        mine.piece = left.ifEmpty { mine.rest.removeFirst() }
        mine.said.clear()
        mine.speak(mine.piece)
    }

    private fun run(next: Waiting, passed: Boolean = false) {
        if (queue.firstOrNull() !== next) return
        val since = next.due ?: now().also { next.due = it }
        // Two waits that know nothing of each other. A sentence is let go once it was sorted, and a voice only takes time, so neither can wait for the other.
        if (unsettled) { due = next; return }
        if (lost(since)) return refuse(Phrases.tooNoisy)
        val wait = unknown(since)
        if (wait > 0) return soon(next, wait)
        if (pass != null && !passed) {
            // It stays the first in the queue, so a no still finds it there. When more words follow, this answer came too early.
            val mine = ++next.turn
            val wanted = { queue.firstOrNull() === next && next.turn == mine }
            return pass(since, wanted) { ok -> if (wanted()) if (ok) run(next, passed = true) else refuse(if (lost(since)) Phrases.tooNoisy else Phrases.watchSilent) }
        }
        queue.removeFirst()
        if (next.goes()) {
            ran[next.key] = now()
            next.action()
        }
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
